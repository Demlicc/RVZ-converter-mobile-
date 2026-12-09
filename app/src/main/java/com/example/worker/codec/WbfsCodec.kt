package com.example.worker.codec

import com.example.model.WiiDiscItem
import java.io.Closeable
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Genuine Wii Backup File System (WBFS) container reader & writer.
 * Supports:
 *  - Standard 2 MiB WBFS sector layout (`wbfs_sec_sz_s = 21`)
 *  - Wii partition table inspection & Update/Channel partition scrubbing (`--psel data`)
 *  - FAT32 4 GiB-aligned splitting (`.wbfs`, `.wbf1`, `.wbf2`)
 *  - Reading WBFS (+ split parts) back into a full 1:1 Wii ISO stream
 */
object WbfsCodec {

    const val HD_SECTOR_SIZE = 512
    const val HD_SECTOR_SHIFT = 9
    const val WBFS_SECTOR_SHIFT = 21 // 2 MiB blocks
    const val WBFS_SECTOR_SIZE = 1 shl WBFS_SECTOR_SHIFT // 2,097,152 bytes

    data class WiiPartitionSpan(
        val offsetBytes: Long,
        val endBytes: Long,
        val type: Int, // 0 = DATA, 1 = UPDATE, 2 = CHANNEL
    )

    interface SplitOutputSink : Closeable {
        fun openNextPart(partIndex: Int): OutputStream
    }

    /**
     * Parses the Wii partition table at disc offset 0x40000 and returns partition spans.
     */
    fun readWiiPartitionTable(readDiscRange: (offset: Long, length: Int) -> ByteArray): List<WiiPartitionSpan> {
        val header = readDiscRange(0x40000L, 0x20)
        if (header.size < 0x20) return emptyList()
        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)

        val result = mutableListOf<WiiPartitionSpan>()
        // Wii supports up to 4 partition tables at 0x40000 (each 8 bytes: u32 count, u32 offset >> 2)
        for (tableIdx in 0 until 4) {
            val count = buf.int
            val tableOff = (buf.int.toLong() and 0xFFFFFFFFL) shl 2
            if (count <= 0 || count > 32 || tableOff < 0x40000L || tableOff > 0x50000L) continue

            val entriesBytes = readDiscRange(tableOff, count * 8)
            if (entriesBytes.size < count * 8) continue
            val eBuf = ByteBuffer.wrap(entriesBytes).order(ByteOrder.BIG_ENDIAN)
            for (i in 0 until count) {
                val pOff = (eBuf.int.toLong() and 0xFFFFFFFFL) shl 2
                val pType = eBuf.int
                if (pOff >= 0x50000L) {
                    // Read partition header at pOff + 0x2B8 (data_offset) and pOff + 0x2BC (data_size)
                    val pInfo = readDiscRange(pOff + 0x2B4L, 12)
                    val endOffset = if (pInfo.size >= 12) {
                        val piBuf = ByteBuffer.wrap(pInfo).order(ByteOrder.BIG_ENDIAN)
                        val tmdOff = (piBuf.int.toLong() and 0xFFFFFFFFL) shl 2
                        val dataOff = (piBuf.int.toLong() and 0xFFFFFFFFL) shl 2
                        val dataSize = (piBuf.int.toLong() and 0xFFFFFFFFL) shl 2
                        val candidateEnd = pOff + dataOff + dataSize
                        if (dataSize > 0 && candidateEnd > pOff) candidateEnd else (pOff + 0x10000000L)
                    } else {
                        pOff + 0x10000000L
                    }
                    result.add(WiiPartitionSpan(offsetBytes = pOff, endBytes = endOffset, type = pType))
                }
            }
        }
        return result.sortedBy { it.offsetBytes }
    }

    /**
     * Determines which 2 MiB WBFS blocks of a Wii disc should be included in the .wbfs output.
     */
    fun computeKeptBlockIndices(
        isoFileSize: Long,
        partitions: List<WiiPartitionSpan>,
        scrubUpdatePartition: Boolean,
    ): List<Int> {
        val totalBlocks = ((isoFileSize + WBFS_SECTOR_SIZE - 1) / WBFS_SECTOR_SIZE).toInt()
        if (partitions.isEmpty()) {
            return (0 until totalBlocks).toList()
        }

        val kept = mutableListOf<Int>()
        for (blockIdx in 0 until totalBlocks) {
            val blockStart = blockIdx.toLong() * WBFS_SECTOR_SIZE
            val blockEnd = blockStart + WBFS_SECTOR_SIZE

            // Block 0 always holds disc header, partition table & region info
            if (blockIdx == 0) {
                kept.add(blockIdx)
                continue
            }

            // Include if block overlaps any kept partition
            val overlapsKeptPartition = partitions.any { p ->
                val keepPartition = if (scrubUpdatePartition) p.type == 0 else true
                keepPartition && p.endBytes > blockStart && p.offsetBytes < blockEnd
            }
            if (overlapsKeptPartition) {
                kept.add(blockIdx)
            }
        }
        return if (kept.isEmpty()) listOf(0) else kept
    }

    /**
     * Writes a complete, spec-compliant WBFS file (with optional FAT32 splitting at 4 GiB - 32 KiB)
     * from any random-access disc block provider.
     */
    suspend fun writeWbfsContainer(
        isoFileSize: Long,
        discHeader256: ByteArray,
        keptBlockIndices: List<Int>,
        enableFat32Split: Boolean,
        splitThresholdBytes: Long = WiiDiscItem.FAT32_SPLIT_THRESHOLD_BYTES,
        verifyCrc32: Boolean,
        readBlock: suspend (blockIndex: Int, blockSize: Int) -> ByteArray,
        sink: SplitOutputSink,
        onProgress: suspend (blocksWritten: Int, totalBlocksToWrite: Int, partIndex: Int, bytesWrittenTotal: Long) -> Unit,
    ): WbfsWriteResult {
        val totalDiscWbfsBlocks = ((isoFileSize + WBFS_SECTOR_SIZE - 1) / WBFS_SECTOR_SIZE).toInt()
        val totalDataSectors = keptBlockIndices.size
        val totalWbfsSectors = 1 + totalDataSectors // sector 0 = header + wlba, 1..N = data
        val totalFileBytes = totalWbfsSectors.toLong() * WBFS_SECTOR_SIZE
        val totalHdSectors = (totalFileBytes / HD_SECTOR_SIZE).toInt()

        // Construct WBFS Sector 0 (2 MiB)
        val sector0 = ByteArray(WBFS_SECTOR_SIZE)
        val hBuf = ByteBuffer.wrap(sector0).order(ByteOrder.BIG_ENDIAN)
        // wbfs_head_t (512 bytes)
        hBuf.put('W'.code.toByte())
        hBuf.put('B'.code.toByte())
        hBuf.put('F'.code.toByte())
        hBuf.put('S'.code.toByte())
        hBuf.putInt(totalHdSectors)
        hBuf.put(HD_SECTOR_SHIFT.toByte())
        hBuf.put(WBFS_SECTOR_SHIFT.toByte())
        hBuf.putShort(0) // padding
        hBuf.put(1) // disc_table[0] = 1 (disc present in slot 0)

        // wbfs_disc_info_t at offset 0x200: 256-byte disc header + wlba_table (u16 per block)
        val headerCopyLen = minOf(discHeader256.size, 0x100)
        System.arraycopy(discHeader256, 0, sector0, 0x200, headerCopyLen)

        val wlbaStart = 0x300
        keptBlockIndices.forEachIndexed { wbfsIdx, discBlockIdx ->
            if (discBlockIdx < totalDiscWbfsBlocks && wlbaStart + discBlockIdx * 2 + 1 < WBFS_SECTOR_SIZE) {
                val wbfsSectorNum = wbfsIdx + 1
                sector0[wlbaStart + discBlockIdx * 2] = ((wbfsSectorNum ushr 8) and 0xFF).toByte()
                sector0[wlbaStart + discBlockIdx * 2 + 1] = (wbfsSectorNum and 0xFF).toByte()
            }
        }

        val crc32 = CRC32()
        var partIndex = 0
        var outStream = sink.openNextPart(partIndex)
        var currentPartBytes = 0L
        var totalBytesWritten = 0L

        try {
            if (verifyCrc32) crc32.update(sector0, 0, sector0.size)
            outStream.write(sector0)
            currentPartBytes += sector0.size
            totalBytesWritten += sector0.size

            keptBlockIndices.forEachIndexed { idx, discBlockIdx ->
                val blockBytes = readBlock(discBlockIdx, WBFS_SECTOR_SIZE)
                val paddedBlock = if (blockBytes.size == WBFS_SECTOR_SIZE) {
                    blockBytes
                } else {
                    blockBytes.copyOf(WBFS_SECTOR_SIZE)
                }

                if (enableFat32Split && currentPartBytes + paddedBlock.size > splitThresholdBytes) {
                    outStream.flush()
                    outStream.close()
                    partIndex++
                    currentPartBytes = 0L
                    outStream = sink.openNextPart(partIndex)
                }

                if (verifyCrc32) crc32.update(paddedBlock, 0, paddedBlock.size)
                outStream.write(paddedBlock)
                currentPartBytes += paddedBlock.size
                totalBytesWritten += paddedBlock.size

                onProgress(idx + 1, totalDataSectors, partIndex, totalBytesWritten)
            }

            outStream.flush()
            outStream.close()
        } catch (t: Throwable) {
            runCatching { outStream.close() }
            throw t
        }

        return WbfsWriteResult(
            totalBytesWritten = totalBytesWritten,
            partCount = partIndex + 1,
            crc32Value = if (verifyCrc32) crc32.value else null,
        )
    }

    /**
     * Reads a .wbfs file (single or multi-part) and streams reconstructed 1:1 Wii ISO blocks.
     */
    suspend fun streamWbfsAsIso(
        partSources: List<SeekableByteSource>,
        splitSizeBytes: Long = WiiDiscItem.FAT32_SPLIT_THRESHOLD_BYTES,
        onChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit,
    ) {
        require(partSources.isNotEmpty()) { "Keine WBFS-Quelldatei vorhanden." }
        val head = partSources.first().readExactAt(0L, 0x20)
        require(head.size >= 12 && head[0] == 'W'.code.toByte() && head[1] == 'B'.code.toByte()) {
            "Ungültiger WBFS-Header."
        }
        val wbfsShift = head[9].toInt() and 0xFF
        val wbfsSecSize = 1 shl wbfsShift.coerceIn(19, 24)
        val hdSecSize = 1 shl (head[8].toInt() and 0xFF).coerceIn(9, 12)

        val discHeader = partSources.first().readExactAt(hdSecSize.toLong(), 0x100)
        val isDualLayer = discHeader.size >= 0x62 && (discHeader[0x60].toInt() == 0) // heuristic; default single-layer unless blocks > 2242
        val maxBlocksGuess = ((WiiDiscItem.WII_DUAL_LAYER_ISO_BYTES + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val wlbaBytes = partSources.first().readExactAt(hdSecSize.toLong() + 0x100L, maxBlocksGuess * 2)
        val wBuf = ByteBuffer.wrap(wlbaBytes).order(ByteOrder.BIG_ENDIAN)

        var highestNonZeroBlock = 0
        val wlba = IntArray(maxBlocksGuess) { idx ->
            val v = if (wBuf.remaining() >= 2) (wBuf.short.toInt() and 0xFFFF) else 0
            if (v > 0) highestNonZeroBlock = idx
            v
        }
        val isoSize = if (highestNonZeroBlock * wbfsSecSize.toLong() > WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES) {
            WiiDiscItem.WII_DUAL_LAYER_ISO_BYTES
        } else {
            WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES
        }
        val totalBlocks = ((isoSize + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val zeroBlock = ByteArray(wbfsSecSize)

        for (blockIdx in 0 until totalBlocks) {
            val discOffset = blockIdx.toLong() * wbfsSecSize
            val outLen = minOf(wbfsSecSize.toLong(), isoSize - discOffset).toInt()
            val wbfsSector = wlba[blockIdx]
            val blockData = if (wbfsSector == 0) {
                zeroBlock
            } else {
                readAcrossParts(partSources, wbfsSector.toLong() * wbfsSecSize, wbfsSecSize, splitSizeBytes)
            }
            onChunk(discOffset, blockData, outLen)
        }
    }

    private fun readAcrossParts(
        parts: List<SeekableByteSource>,
        virtualOffset: Long,
        length: Int,
        fallbackPartSize: Long,
    ): ByteArray {
        val out = ByteArray(length)
        var remaining = length
        var outPos = 0
        var vOffset = virtualOffset

        while (remaining > 0) {
            var accum = 0L
            var targetPart: SeekableByteSource? = null
            var localOffset = 0L
            for (part in parts) {
                val pSize = part.size.coerceAtLeast(fallbackPartSize)
                if (vOffset < accum + pSize) {
                    targetPart = part
                    localOffset = vOffset - accum
                    break
                }
                accum += pSize
            }
            if (targetPart == null) break
            val available = (targetPart.size - localOffset).coerceAtMost(remaining.toLong()).toInt()
            if (available <= 0) break
            val read = targetPart.readAt(localOffset, out, outPos, available)
            if (read <= 0) break
            outPos += read
            remaining -= read
            vOffset += read
        }
        return out
    }

    data class WbfsWriteResult(
        val totalBytesWritten: Long,
        val partCount: Int,
        val crc32Value: Long?,
    )
}
