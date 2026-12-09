package com.example.worker.codec

import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.LZMA2InputStream
import org.tukaani.xz.LZMAInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin + JNI-Zstd decoder for Dolphin RVZ / WIA disc archives.
 * Reconstructs raw 1:1 Wii/GameCube disc sectors (including Wii AES-128-CBC encryption,
 * full 64-sector cluster SHA-1 H0/H1/H2 hash reconstruction, wia_except_list_t patching,
 * normalized raw_data regions, and RVZ LFG junk sectors).
 */
class RvzWiaDecoder(private val source: SeekableByteSource) {

    enum class CompressionType(val id: Int, val label: String) {
        NONE(0, "Keine"),
        PURGE(1, "Purge"),
        BZIP2(2, "Bzip2"),
        LZMA(3, "LZMA"),
        LZMA2(4, "LZMA2"),
        ZSTANDARD(5, "Zstandard");

        companion object {
            fun fromId(id: Int): CompressionType =
                entries.firstOrNull { it.id == id }
                    ?: error("Unbekannte RVZ/WIA-Kompression: $id")
        }
    }

    data class FileHeader(
        val isRvz: Boolean,
        val version: Int,
        val versionCompatible: Int,
        val discHeadSize: Int,
        val discHash: ByteArray,
        val isoFileSize: Long,
        val wiaFileSize: Long,
        val fileHeadHash: ByteArray,
    )

    data class DiscHeader(
        val discType: Int,
        val compression: CompressionType,
        val comprLevel: Int,
        val chunkSize: Int,
        val dhead: ByteArray,
        val nParts: Int,
        val partEntrySize: Int,
        val partOffset: Long,
        val partHash: ByteArray,
        val nRawData: Int,
        val rawDataOffset: Long,
        val rawDataSize: Int,
        val nGroups: Int,
        val groupOffset: Long,
        val groupSize: Int,
        val comprDataLen: Int,
        val comprData: ByteArray,
    )

    data class PartDataRegion(
        val firstSector: Long,
        val nSectors: Long,
        val groupIndex: Int,
        val nGroups: Int,
    )

    data class PartitionEntry(
        val key: ByteArray,
        val pd0: PartDataRegion,
        val pd1: PartDataRegion,
    )

    data class RawDataEntry(
        val rawDataOffset: Long,
        val rawDataSize: Long,
        val groupIndex: Int,
        val nGroups: Int,
    )

    data class GroupEntry(
        val dataOffset: Long,
        val dataSize: Int,
        val isCompressed: Boolean,
        val rvzPackedSize: Int,
    )

    data class ExceptionEntry(
        val offset: Int,
        val hash: ByteArray,
    )

    data class ArchiveMetadata(
        val fileHeader: FileHeader,
        val discHeader: DiscHeader,
        val partitions: List<PartitionEntry>,
        val rawDataEntries: List<RawDataEntry>,
        val groups: List<GroupEntry>,
        val headerIntegrityVerified: Boolean,
    )

    fun readAndVerifyArchive(verifyHashes: Boolean = true): ArchiveMetadata {
        val fhBytes = source.readExactAt(0L, 0x48)
        require(fhBytes.size == 0x48) { "Datei zu klein für RVZ/WIA-Header (${fhBytes.size} Bytes)." }

        val magic = fhBytes.copyOfRange(0, 4)
        val isRvz = magic.contentEquals(byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'Z'.code.toByte(), 0x01))
        val isWia = magic.contentEquals(byteArrayOf('W'.code.toByte(), 'I'.code.toByte(), 'A'.code.toByte(), 0x01))
        require(isRvz || isWia) { "Ungültige Magie: Keine RVZ- oder WIA-Datei." }

        val fhBuf = ByteBuffer.wrap(fhBytes).order(ByteOrder.BIG_ENDIAN)
        fhBuf.position(4)
        val version = fhBuf.int
        val versionCompatible = fhBuf.int
        val discHeadSize = fhBuf.int
        val discHash = ByteArray(20).also { fhBuf.get(it) }
        val isoFileSize = fhBuf.long
        val wiaFileSize = fhBuf.long
        val fileHeadHash = ByteArray(20).also { fhBuf.get(it) }

        val fileHeader = FileHeader(
            isRvz = isRvz,
            version = version,
            versionCompatible = versionCompatible,
            discHeadSize = discHeadSize,
            discHash = discHash,
            isoFileSize = isoFileSize,
            wiaFileSize = wiaFileSize,
            fileHeadHash = fileHeadHash,
        )

        var integrityOk = true
        if (verifyHashes) {
            val sha1 = MessageDigest.getInstance("SHA-1")
            val computedFhHash = sha1.digest(fhBytes.copyOfRange(0, 0x34))
            if (!computedFhHash.contentEquals(fileHeadHash)) {
                integrityOk = false
            }
        }

        val dhReadSize = discHeadSize.coerceAtLeast(0xDC)
        val dhBytes = source.readExactAt(0x48L, dhReadSize)
        require(dhBytes.size >= 0xDC) { "RVZ/WIA Disc-Header unvollständig (${dhBytes.size} Bytes)." }

        if (verifyHashes) {
            val sha1 = MessageDigest.getInstance("SHA-1")
            val computedDhHash = sha1.digest(dhBytes.copyOfRange(0, dhReadSize))
            if (!computedDhHash.contentEquals(discHash)) {
                integrityOk = false
            }
        }

        val dhBuf = ByteBuffer.wrap(dhBytes).order(ByteOrder.BIG_ENDIAN)
        val discType = dhBuf.int
        val compression = CompressionType.fromId(dhBuf.int)
        val comprLevel = dhBuf.int
        val chunkSize = dhBuf.int
        val dhead = ByteArray(0x80).also { dhBuf.get(it) }
        val nParts = dhBuf.int
        val partEntrySize = dhBuf.int
        val partOffset = dhBuf.long
        val partHash = ByteArray(20).also { dhBuf.get(it) }
        val nRawData = dhBuf.int
        val rawDataOffset = dhBuf.long
        val rawDataSize = dhBuf.int
        val nGroups = dhBuf.int
        val groupOffset = dhBuf.long
        val groupSize = dhBuf.int
        val comprDataLen = dhBuf.get().toInt() and 0xFF
        val comprData = ByteArray(7).also { dhBuf.get(it) }

        require(chunkSize >= SECTOR_SIZE && chunkSize % SECTOR_SIZE == 0) {
            "Ungültige RVZ/WIA Chunk-Größe: $chunkSize Bytes."
        }

        val discHeader = DiscHeader(
            discType = discType,
            compression = compression,
            comprLevel = comprLevel,
            chunkSize = chunkSize,
            dhead = dhead,
            nParts = nParts,
            partEntrySize = partEntrySize,
            partOffset = partOffset,
            partHash = partHash,
            nRawData = nRawData,
            rawDataOffset = rawDataOffset,
            rawDataSize = rawDataSize,
            nGroups = nGroups,
            groupOffset = groupOffset,
            groupSize = groupSize,
            comprDataLen = comprDataLen,
            comprData = comprData,
        )

        // Read partitions (wia_part_t = 48 bytes per entry)
        val partitions = mutableListOf<PartitionEntry>()
        if (nParts > 0 && partOffset > 0L) {
            val pStride = partEntrySize.coerceAtLeast(48)
            val partBytes = source.readExactAt(partOffset, nParts * pStride)
            require(partBytes.size == nParts * pStride) {
                "Partitionstabelle unvollständig (${partBytes.size}/${nParts * pStride})."
            }
            if (verifyHashes) {
                val computedPartHash = MessageDigest.getInstance("SHA-1").digest(partBytes)
                if (!computedPartHash.contentEquals(partHash)) {
                    integrityOk = false
                }
            }
            for (i in 0 until nParts) {
                val pBuf = ByteBuffer.wrap(partBytes, i * pStride, pStride).order(ByteOrder.BIG_ENDIAN)
                val key = ByteArray(16).also { pBuf.get(it) }
                val pd0 = PartDataRegion(
                    firstSector = pBuf.int.toLong() and 0xFFFFFFFFL,
                    nSectors = pBuf.int.toLong() and 0xFFFFFFFFL,
                    groupIndex = pBuf.int,
                    nGroups = pBuf.int,
                )
                val pd1 = PartDataRegion(
                    firstSector = pBuf.int.toLong() and 0xFFFFFFFFL,
                    nSectors = pBuf.int.toLong() and 0xFFFFFFFFL,
                    groupIndex = pBuf.int,
                    nGroups = pBuf.int,
                )
                partitions.add(PartitionEntry(key, pd0, pd1))
            }
        }

        // Read compressed raw_data table (wia_raw_data_t = 24 bytes per entry)
        // Per WiaAndRvz.md: round raw_data_off down to previous multiple of 0x8000 and add delta to raw_data_size.
        val rawDataEntries = mutableListOf<RawDataEntry>()
        if (nRawData > 0 && rawDataOffset > 0L && rawDataSize > 0) {
            val compRawBytes = source.readExactAt(rawDataOffset, rawDataSize)
            require(compRawBytes.size == rawDataSize) {
                "RawData-Tabelle unvollständig (${compRawBytes.size}/$rawDataSize)."
            }
            val rawBytes = if (compression == CompressionType.PURGE) {
                compRawBytes
            } else {
                decompressStream(
                    compressed = compRawBytes,
                    compression = compression,
                    comprData = comprData,
                    comprDataLen = comprDataLen,
                )
            }
            val expectedRawTableBytes = nRawData * 24
            require(rawBytes.size >= expectedRawTableBytes) {
                "Dekomprimierte RawData-Tabelle zu klein (${rawBytes.size}/$expectedRawTableBytes)."
            }
            val rBuf = ByteBuffer.wrap(rawBytes).order(ByteOrder.BIG_ENDIAN)
            repeat(nRawData) {
                val rawOff = rBuf.long
                val rawSz = rBuf.long
                val gIdx = rBuf.int
                val gCount = rBuf.int
                val alignedOff = rawOff and -SECTOR_SIZE.toLong()
                val alignedSz = rawSz + (rawOff - alignedOff)
                rawDataEntries.add(
                    RawDataEntry(
                        rawDataOffset = alignedOff,
                        rawDataSize = alignedSz,
                        groupIndex = gIdx,
                        nGroups = gCount,
                    )
                )
            }
        }

        // Read compressed group table:
        //  - RVZ: rvz_group_t = 12 bytes (u32 data_off4, u32 data_size [MSB compressed], u32 rvz_packed_size)
        //  - WIA: wia_group_t = 8 bytes  (u32 data_off4, u32 data_size)
        val groups = mutableListOf<GroupEntry>()
        if (nGroups > 0 && groupOffset > 0L && groupSize > 0) {
            val entryBytes = if (isRvz) 12 else 8
            val compGroupBytes = source.readExactAt(groupOffset, groupSize)
            require(compGroupBytes.size == groupSize) {
                "Group-Tabelle unvollständig (${compGroupBytes.size}/$groupSize)."
            }
            val groupBytes = if (compression == CompressionType.PURGE) {
                compGroupBytes
            } else {
                decompressStream(
                    compressed = compGroupBytes,
                    compression = compression,
                    comprData = comprData,
                    comprDataLen = comprDataLen,
                )
            }
            val expectedGroupTableBytes = nGroups * entryBytes
            require(groupBytes.size >= expectedGroupTableBytes) {
                "Dekomprimierte Group-Tabelle zu klein (${groupBytes.size}/$expectedGroupTableBytes)."
            }
            val gBuf = ByteBuffer.wrap(groupBytes).order(ByteOrder.BIG_ENDIAN)
            repeat(nGroups) {
                val offField = gBuf.int.toLong() and 0xFFFFFFFFL
                val sizeField = gBuf.int
                if (isRvz) {
                    val rvzPacked = gBuf.int
                    val isCompressed = (sizeField and Int.MIN_VALUE) != 0
                    val dataSz = sizeField and 0x7FFFFFFF
                    groups.add(
                        GroupEntry(
                            dataOffset = offField shl 2,
                            dataSize = dataSz,
                            isCompressed = isCompressed,
                            rvzPackedSize = rvzPacked,
                        )
                    )
                } else {
                    val dataSz = sizeField and 0x7FFFFFFF
                    val isCompressed = compression != CompressionType.NONE && dataSz > 0
                    groups.add(
                        GroupEntry(
                            dataOffset = offField shl 2,
                            dataSize = dataSz,
                            isCompressed = isCompressed,
                            rvzPackedSize = 0,
                        )
                    )
                }
            }
        }

        return ArchiveMetadata(
            fileHeader = fileHeader,
            discHeader = discHeader,
            partitions = partitions,
            rawDataEntries = rawDataEntries,
            groups = groups,
            headerIntegrityVerified = integrityOk,
        )
    }

    /**
     * Creates a stateful decoding session with a single-cluster and single-raw-group cache
     * so sequential or random-access reads never re-decompress or re-encrypt the same cluster.
     */
    fun openSession(meta: ArchiveMetadata): DecoderSession = DecoderSession(meta)

    /**
     * Streams the entire reconstructed 1:1 disc image from offset 0..isoFileSize sequentially.
     * Independent 2-MiB Wii partition clusters are decoded & encrypted in parallel on Dispatchers.Default
     * while strictly emitting chunks in sequential disc offset order.
     */
    suspend fun streamDiscAsIso(
        meta: ArchiveMetadata,
        onChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit,
    ) = coroutineScope {
        val session = openSession(meta)
        val totalIsoSize = meta.fileHeader.isoFileSize
        val streamBufSize = 0x80000 // 512 KiB buffer for raw/unencrypted regions
        val rawBuf = ByteArray(streamBufSize)
        val workerScratch = ThreadLocal.withInitial { EncryptScratch() }

        var offset = 0L
        while (offset < totalIsoSize) {
            coroutineContext.ensureActive()
            val nextPart = session.nextPartitionAtOrAfter(offset)
            if (nextPart == null || offset < nextPart.startOffset) {
                val gapEnd = minOf(totalIsoSize, nextPart?.startOffset ?: totalIsoSize)
                while (offset < gapEnd) {
                    coroutineContext.ensureActive()
                    val outLen = minOf(streamBufSize.toLong(), gapEnd - offset).toInt()
                    session.readRangeInto(offset, rawBuf, 0, outLen)
                    onChunk(offset, rawBuf, outLen)
                    offset += outLen
                }
            } else {
                val partEnd = minOf(totalIsoSize, nextPart.endOffset)
                val firstCluster = (offset - nextPart.startOffset) / CLUSTER_BYTES
                val totalPartClusters = (nextPart.region.nSectors + SECTORS_PER_CLUSTER - 1) / SECTORS_PER_CLUSTER
                val lastCluster = ((partEnd - 1 - nextPart.startOffset) / CLUSTER_BYTES).coerceAtMost(totalPartClusters - 1)

                val prefetchWindow = PREFETCH_CLUSTER_COUNT
                val queue = ArrayDeque<Pair<Long, Deferred<ByteArray>>>(prefetchWindow)
                val sharedLargeGroups = if (session.sectorsPerGroup > SECTORS_PER_CLUSTER) {
                    HashMap<Int, Deferred<DecodedPartGroup>>(prefetchWindow)
                } else null

                var nextToSchedule = firstCluster
                var nextToEmit = firstCluster

                try {
                    while (nextToEmit <= lastCluster) {
                        coroutineContext.ensureActive()
                        while (nextToSchedule <= lastCluster && queue.size < prefetchWindow) {
                            val cIdx = nextToSchedule++
                            val cSectors = minOf(
                                SECTORS_PER_CLUSTER.toLong(),
                                nextPart.region.nSectors - cIdx * SECTORS_PER_CLUSTER,
                            ).toInt()

                            val preloadedGroupDeferred: Deferred<DecodedPartGroup>? =
                                if (sharedLargeGroups != null) {
                                    val clusterStartSectorInRegion = cIdx * SECTORS_PER_CLUSTER
                                    val gInRegion = (clusterStartSectorInRegion / session.sectorsPerGroup).toInt()
                                    val groupIdx = nextPart.region.groupIndex + gInRegion
                                    sharedLargeGroups.getOrPut(groupIdx) {
                                        val groupFirstSector = gInRegion.toLong() * session.sectorsPerGroup
                                        val groupSectorCount = minOf(
                                            session.sectorsPerGroup.toLong(),
                                            nextPart.region.nSectors - groupFirstSector,
                                        ).toInt()
                                        val numExceptLists =
                                            ((groupSectorCount + SECTORS_PER_CLUSTER - 1) / SECTORS_PER_CLUSTER).coerceAtLeast(1)
                                        async(Dispatchers.Default) {
                                            session.decodePartitionGroup(
                                                groupIdx = groupIdx,
                                                sectorsInGroup = groupSectorCount,
                                                numExceptLists = numExceptLists,
                                            )
                                        }
                                    }
                                } else null

                            val clusterDeferred = async(Dispatchers.Default) {
                                val predecoded = preloadedGroupDeferred?.await()
                                val scratch = workerScratch.get()!!
                                session.buildEncryptedClusterConcurrent(
                                    part = nextPart,
                                    clusterIdx = cIdx,
                                    clusterSectors = cSectors,
                                    predecodedLargeGroup = predecoded,
                                    scratch = scratch,
                                )
                            }
                            queue.addLast(cIdx to clusterDeferred)
                        }

                        val (emittedIdx, deferredBytes) = queue.removeFirst()
                        val clusterBytes = deferredBytes.await()
                        val cDiscStart = nextPart.startOffset + emittedIdx * CLUSTER_BYTES
                        val srcStart = (offset - cDiscStart).toInt().coerceAtLeast(0)
                        val emitLen = minOf(
                            (clusterBytes.size - srcStart).toLong(),
                            partEnd - offset,
                        ).toInt()
                        if (emitLen > 0) {
                            if (srcStart == 0) {
                                onChunk(offset, clusterBytes, emitLen)
                            } else {
                                onChunk(offset, clusterBytes.copyOfRange(srcStart, srcStart + emitLen), emitLen)
                            }
                            offset += emitLen
                        }

                        if (sharedLargeGroups != null) {
                            val curGroup = nextPart.region.groupIndex +
                                ((emittedIdx * SECTORS_PER_CLUSTER) / session.sectorsPerGroup).toInt()
                            sharedLargeGroups.keys.removeAll { it < curGroup - 1 }
                        }
                        nextToEmit++
                    }
                } catch (t: Throwable) {
                    queue.forEach { it.second.cancel() }
                    sharedLargeGroups?.values?.forEach { it.cancel() }
                    throw t
                }
            }
        }
    }

    /**
     * Reads an arbitrary range from the reconstructed 1:1 disc (used for random access & inspection).
     */
    fun readDiscBlock(
        meta: ArchiveMetadata,
        discOffset: Long,
        length: Int,
        session: DecoderSession = openSession(meta),
    ): ByteArray {
        val out = ByteArray(length)
        session.readRangeInto(discOffset, out, 0, length)
        return out
    }

    internal class EncryptScratch {
        val sha1: MessageDigest = MessageDigest.getInstance("SHA-1")
        val aesCipher: Cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val zeroIv = IvParameterSpec(ByteArray(16))
        val h1Table = ByteArray(8 * 20)
        val h2Table = ByteArray(8 * 20)
        val encHashBuf = ByteArray(HASH_SIZE)
        val encDataBuf = ByteArray(PAYLOAD_SIZE)
    }

    inner class DecoderSession(private val meta: ArchiveMetadata) {
        internal val chunkSize = meta.discHeader.chunkSize
        internal val sectorsPerGroup = chunkSize / SECTOR_SIZE

        private val rawRegions = meta.rawDataEntries
            .filter { it.rawDataSize > 0L && it.nGroups > 0 }
            .sortedBy { it.rawDataOffset }

        private val partRegions = buildList {
            var id = 0
            for (p in meta.partitions) {
                if (p.pd0.nSectors > 0 && p.pd0.nGroups > 0) {
                    add(PartitionRegion(id++, p.key, p.pd0))
                }
                if (p.pd1.nSectors > 0 && p.pd1.nGroups > 0) {
                    add(PartitionRegion(id++, p.key, p.pd1))
                }
            }
        }.sortedBy { it.startOffset }

        private var cachedRawGroupIdx = -1
        private var cachedRawBytes: ByteArray = ByteArray(0)

        private var cachedPartRegionId = -1
        private var cachedClusterIdx = -1L
        private var cachedClusterBytes: ByteArray = ByteArray(0)

        private val sessionScratch = EncryptScratch()

        internal fun nextPartitionAtOrAfter(offset: Long): PartitionRegion? =
            partRegions.firstOrNull { it.endOffset > offset }

        fun readRangeInto(discOffset: Long, outBuf: ByteArray, outOffset: Int, length: Int) {
            if (length <= 0) return
            java.util.Arrays.fill(outBuf, outOffset, outOffset + length, 0.toByte())
            val reqEnd = discOffset + length

            // 1. Copy overlapping raw_data groups
            for (raw in rawRegions) {
                val rawStart = raw.rawDataOffset
                val rawEnd = rawStart + raw.rawDataSize
                if (rawEnd <= discOffset) continue
                if (rawStart >= reqEnd) break

                val overlapStart = maxOf(discOffset, rawStart)
                val overlapEnd = minOf(reqEnd, rawEnd)
                val firstGroupInRaw = ((overlapStart - rawStart) / chunkSize).toInt().coerceIn(0, raw.nGroups - 1)
                val lastGroupInRaw = (((overlapEnd - 1) - rawStart) / chunkSize).toInt().coerceIn(0, raw.nGroups - 1)

                for (gInRaw in firstGroupInRaw..lastGroupInRaw) {
                    val gDiscStart = rawStart + gInRaw.toLong() * chunkSize
                    val gDiscEnd = minOf(rawEnd, gDiscStart + chunkSize)
                    val copyStart = maxOf(overlapStart, gDiscStart)
                    val copyEnd = minOf(overlapEnd, gDiscEnd)
                    if (copyStart >= copyEnd) continue

                    val expectedGroupLen = (gDiscEnd - gDiscStart).toInt()
                    val decoded = getRawGroupBytes(raw.groupIndex + gInRaw, expectedGroupLen)
                    val srcPos = (copyStart - gDiscStart).toInt()
                    val dstPos = outOffset + (copyStart - discOffset).toInt()
                    val copyLen = (copyEnd - copyStart).toInt().coerceAtMost(decoded.size - srcPos)
                    if (copyLen > 0) {
                        System.arraycopy(decoded, srcPos, outBuf, dstPos, copyLen)
                    }
                }
            }

            // 2. Copy overlapping Wii partition clusters (both pd0 and pd1 are encrypted + hashed)
            for (part in partRegions) {
                if (part.endOffset <= discOffset) continue
                if (part.startOffset >= reqEnd) break

                val overlapStart = maxOf(discOffset, part.startOffset)
                val overlapEnd = minOf(reqEnd, part.endOffset)
                val firstCluster = ((overlapStart - part.startOffset) / CLUSTER_BYTES)
                val lastCluster = (((overlapEnd - 1) - part.startOffset) / CLUSTER_BYTES)

                for (clusterIdx in firstCluster..lastCluster) {
                    val cDiscStart = part.startOffset + clusterIdx * CLUSTER_BYTES
                    val cSectors = minOf(SECTORS_PER_CLUSTER.toLong(), part.region.nSectors - clusterIdx * SECTORS_PER_CLUSTER).toInt()
                    if (cSectors <= 0) continue
                    val cDiscEnd = cDiscStart + cSectors.toLong() * SECTOR_SIZE
                    val copyStart = maxOf(overlapStart, cDiscStart)
                    val copyEnd = minOf(overlapEnd, cDiscEnd)
                    if (copyStart >= copyEnd) continue

                    val encryptedCluster = getEncryptedClusterBytes(part, clusterIdx, cSectors)
                    val srcPos = (copyStart - cDiscStart).toInt()
                    val dstPos = outOffset + (copyStart - discOffset).toInt()
                    val copyLen = (copyEnd - copyStart).toInt().coerceAtMost(encryptedCluster.size - srcPos)
                    if (copyLen > 0) {
                        System.arraycopy(encryptedCluster, srcPos, outBuf, dstPos, copyLen)
                    }
                }
            }

            // 3. Always supply the first 0x80 bytes of the disc from wia_disc_t.dhead
            if (discOffset < 0x80L) {
                val hdrEnd = minOf(0x80L, reqEnd)
                val hdrCopyLen = (hdrEnd - discOffset).toInt()
                if (hdrCopyLen > 0) {
                    System.arraycopy(meta.discHeader.dhead, discOffset.toInt(), outBuf, outOffset, hdrCopyLen)
                }
            }
        }

        private fun getRawGroupBytes(groupIdx: Int, expectedBytes: Int): ByteArray {
            if (groupIdx == cachedRawGroupIdx && cachedRawBytes.size == expectedBytes) {
                return cachedRawBytes
            }
            if (groupIdx !in meta.groups.indices) {
                return ByteArray(expectedBytes)
            }
            val group = meta.groups[groupIdx]
            val result = if (group.dataSize == 0) {
                ByteArray(expectedBytes)
            } else {
                val rawStored = source.readExactAt(group.dataOffset, group.dataSize)
                require(rawStored.size == group.dataSize) {
                    "Raw-Gruppe #$groupIdx unvollständig (${rawStored.size}/${group.dataSize})."
                }
                val compression = meta.discHeader.compression
                val afterCompr = if (group.isCompressed) {
                    decompressStream(
                        compressed = rawStored,
                        compression = compression,
                        comprData = meta.discHeader.comprData,
                        comprDataLen = meta.discHeader.comprDataLen,
                        purgeExpectedSize = expectedBytes,
                    )
                } else {
                    rawStored
                }

                if (meta.fileHeader.isRvz && group.rvzPackedSize > 0) {
                    unpackRvzStream(afterCompr, 0, afterCompr.size, expectedBytes)
                        ?: error("RVZ-Packing in Raw-Gruppe #$groupIdx ungültig.")
                } else if (afterCompr.size >= expectedBytes) {
                    afterCompr
                } else {
                    afterCompr.copyOf(expectedBytes)
                }
            }

            cachedRawGroupIdx = groupIdx
            cachedRawBytes = result
            return result
        }

        private fun getEncryptedClusterBytes(
            part: PartitionRegion,
            clusterIdx: Long,
            clusterSectors: Int,
        ): ByteArray {
            if (part.id == cachedPartRegionId && clusterIdx == cachedClusterIdx) {
                return cachedClusterBytes
            }

            val encrypted = buildEncryptedClusterConcurrent(
                part = part,
                clusterIdx = clusterIdx,
                clusterSectors = clusterSectors,
                predecodedLargeGroup = null,
                scratch = sessionScratch,
            )

            cachedPartRegionId = part.id
            cachedClusterIdx = clusterIdx
            cachedClusterBytes = encrypted
            return encrypted
        }

        internal fun buildEncryptedClusterConcurrent(
            part: PartitionRegion,
            clusterIdx: Long,
            clusterSectors: Int,
            predecodedLargeGroup: DecodedPartGroup?,
            scratch: EncryptScratch,
        ): ByteArray {
            val clusterStartSectorInRegion = clusterIdx * SECTORS_PER_CLUSTER

            if (sectorsPerGroup >= SECTORS_PER_CLUSTER) {
                // Chunk size >= 2 MiB: a single group covers 1 or more full 64-sector clusters
                val gInRegion = (clusterStartSectorInRegion / sectorsPerGroup).toInt()
                val groupIdx = part.region.groupIndex + gInRegion
                val groupFirstSector = gInRegion.toLong() * sectorsPerGroup
                val groupSectorCount = minOf(sectorsPerGroup.toLong(), part.region.nSectors - groupFirstSector).toInt()
                val numExceptLists = ((groupSectorCount + SECTORS_PER_CLUSTER - 1) / SECTORS_PER_CLUSTER).coerceAtLeast(1)
                val decodedGroup = predecodedLargeGroup ?: decodePartitionGroup(
                    groupIdx = groupIdx,
                    sectorsInGroup = groupSectorCount,
                    numExceptLists = numExceptLists,
                )

                val clusterOffsetInGroup = (clusterStartSectorInRegion - groupFirstSector).toInt()
                val subClusterIdx = clusterOffsetInGroup / SECTORS_PER_CLUSTER
                val exceptions = if (subClusterIdx < decodedGroup.exceptLists.size) {
                    decodedGroup.exceptLists[subClusterIdx]
                } else {
                    emptyList()
                }

                val srcPayloadOff = clusterOffsetInGroup * PAYLOAD_SIZE
                return encryptWiiCluster(
                    decryptedPayloads = decodedGroup.payload,
                    payloadOffset = srcPayloadOff,
                    nSectors = clusterSectors,
                    partKey = part.key,
                    exceptions = exceptions,
                    scratch = scratch,
                )
            }

            // Chunk size < 2 MiB (e.g. 128 KiB RVZ): merge up to (64 / sectorsPerGroup) groups for full H1/H2 reconstruction
            val clusterPayloads = ByteArray(clusterSectors * PAYLOAD_SIZE)
            val clusterExceptions = mutableListOf<ExceptionEntry>()
            var sectorOffsetInCluster = 0
            while (sectorOffsetInCluster < clusterSectors) {
                val sectorInRegion = clusterStartSectorInRegion + sectorOffsetInCluster
                val gInRegion = (sectorInRegion / sectorsPerGroup).toInt()
                val groupIdx = part.region.groupIndex + gInRegion
                val groupFirstSector = gInRegion.toLong() * sectorsPerGroup
                val groupSectorCount = minOf(sectorsPerGroup.toLong(), part.region.nSectors - groupFirstSector).toInt()

                val decodedGroup = decodePartitionGroup(
                    groupIdx = groupIdx,
                    sectorsInGroup = groupSectorCount,
                    numExceptLists = 1,
                )

                val hashBaseOffset = sectorOffsetInCluster * HASH_SIZE
                decodedGroup.exceptLists.firstOrNull()?.forEach { ex ->
                    clusterExceptions.add(
                        ExceptionEntry(
                            offset = ex.offset + hashBaseOffset,
                            hash = ex.hash,
                        )
                    )
                }

                val copySectors = minOf(groupSectorCount, clusterSectors - sectorOffsetInCluster)
                val copyPayloadBytes = (copySectors * PAYLOAD_SIZE).coerceAtMost(decodedGroup.payload.size)
                if (copyPayloadBytes > 0) {
                    System.arraycopy(
                        decodedGroup.payload,
                        0,
                        clusterPayloads,
                        sectorOffsetInCluster * PAYLOAD_SIZE,
                        copyPayloadBytes,
                    )
                }
                sectorOffsetInCluster += copySectors
            }

            return encryptWiiCluster(
                decryptedPayloads = clusterPayloads,
                payloadOffset = 0,
                nSectors = clusterSectors,
                partKey = part.key,
                exceptions = clusterExceptions,
                scratch = scratch,
            )
        }

        internal fun decodePartitionGroup(
            groupIdx: Int,
            sectorsInGroup: Int,
            numExceptLists: Int,
        ): DecodedPartGroup {
            val expectedPayloadBytes = sectorsInGroup * PAYLOAD_SIZE
            if (groupIdx !in meta.groups.indices) {
                return DecodedPartGroup(emptyList(), ByteArray(expectedPayloadBytes))
            }
            val group = meta.groups[groupIdx]
            if (group.dataSize == 0) {
                return DecodedPartGroup(emptyList(), ByteArray(expectedPayloadBytes))
            }

            val rawStored = source.readExactAt(group.dataOffset, group.dataSize)
            require(rawStored.size == group.dataSize) {
                "Partitions-Gruppe #$groupIdx unvollständig (${rawStored.size}/${group.dataSize})."
            }

            val compression = meta.discHeader.compression
            if (compression == CompressionType.PURGE && group.isCompressed) {
                val parsed = parseExceptionLists(rawStored, 0, numExceptLists)
                    ?: error("PURGE Exception-Liste in Gruppe #$groupIdx ungültig.")
                val alignedStart = (parsed.nextOffset + 3) and -4
                val payload = decompressPurge(
                    compressed = rawStored,
                    startOffset = alignedStart,
                    expectedSize = expectedPayloadBytes,
                )
                return DecodedPartGroup(parsed.lists, payload)
            }

            val afterCompr = if (group.isCompressed) {
                decompressStream(
                    compressed = rawStored,
                    compression = compression,
                    comprData = meta.discHeader.comprData,
                    comprDataLen = meta.discHeader.comprDataLen,
                )
            } else {
                rawStored
            }

            if (meta.fileHeader.isRvz && group.rvzPackedSize > 0) {
                // Layout A (Dolphin WiaAndRvz.md): exception lists + payload were packed together via RVZPack
                val fullUnpacked = unpackRvzWholeStream(afterCompr, 0, afterCompr.size)
                if (fullUnpacked != null) {
                    val parsed = parseExceptionLists(fullUnpacked, 0, numExceptLists)
                    if (parsed != null) {
                        val noPadRem = fullUnpacked.size - parsed.nextOffset
                        val padOffset = (parsed.nextOffset + 3) and -4
                        val padRem = fullUnpacked.size - padOffset
                        if (noPadRem == expectedPayloadBytes || padRem == expectedPayloadBytes) {
                            val dataStart = if (noPadRem == expectedPayloadBytes) parsed.nextOffset else padOffset
                            val payload = fullUnpacked.copyOfRange(dataStart, dataStart + expectedPayloadBytes)
                            return DecodedPartGroup(parsed.lists, payload)
                        }
                    }
                }

                // Layout B fallback: exception lists precede the RVZPack payload
                val parsedBefore = parseExceptionLists(afterCompr, 0, numExceptLists)
                if (parsedBefore != null) {
                    val directUnpacked = unpackRvzStream(afterCompr, parsedBefore.nextOffset, afterCompr.size, expectedPayloadBytes)
                    if (directUnpacked != null) {
                        return DecodedPartGroup(parsedBefore.lists, directUnpacked)
                    }
                    val alignedBefore = (parsedBefore.nextOffset + 3) and -4
                    if (alignedBefore != parsedBefore.nextOffset && alignedBefore <= afterCompr.size) {
                        val alignedUnpacked = unpackRvzStream(afterCompr, alignedBefore, afterCompr.size, expectedPayloadBytes)
                        if (alignedUnpacked != null) {
                            return DecodedPartGroup(parsedBefore.lists, alignedUnpacked)
                        }
                    }
                }

                error("RVZ-Packing der Partitions-Gruppe #$groupIdx konnte nicht dekodiert werden.")
            }

            // Standard uncompressed / compressed without rvz_packed
            val parsed = parseExceptionLists(afterCompr, 0, numExceptLists)
                ?: error("Exception-Liste in Partitions-Gruppe #$groupIdx ungültig.")

            val dataStart = when {
                afterCompr.size - parsed.nextOffset == expectedPayloadBytes -> parsed.nextOffset
                afterCompr.size - ((parsed.nextOffset + 3) and -4) == expectedPayloadBytes -> (parsed.nextOffset + 3) and -4
                !group.isCompressed || compression == CompressionType.NONE -> (parsed.nextOffset + 3) and -4
                else -> parsed.nextOffset
            }

            val payload = ByteArray(expectedPayloadBytes)
            val avail = (afterCompr.size - dataStart).coerceAtLeast(0).coerceAtMost(expectedPayloadBytes)
            if (avail > 0) {
                System.arraycopy(afterCompr, dataStart, payload, 0, avail)
            }
            return DecodedPartGroup(parsed.lists, payload)
        }

        /**
         * Reconstructs Wii sector H0/H1/H2 SHA-1 hashes across the full cluster, applies
         * exception hash overrides, and encrypts each 0x8000-byte sector with AES-128-CBC
         * using reusable scratch buffers to minimize heap allocations.
         */
        private fun encryptWiiCluster(
            decryptedPayloads: ByteArray,
            payloadOffset: Int,
            nSectors: Int,
            partKey: ByteArray,
            exceptions: List<ExceptionEntry>,
            scratch: EncryptScratch,
        ): ByteArray {
            val out = ByteArray(nSectors * SECTOR_SIZE)
            val keySpec = SecretKeySpec(partKey, "AES")
            val sha1 = scratch.sha1
            val aesCipher = scratch.aesCipher
            val zeroIv = scratch.zeroIv
            val h1Table = scratch.h1Table
            val h2Table = scratch.h2Table
            val encHashBuf = scratch.encHashBuf
            val encDataBuf = scratch.encDataBuf

            // 1. Copy 0x7C00 payloads & compute H0 (31 x 20-byte hashes per sector)
            for (s in 0 until nSectors) {
                val sOutBase = s * SECTOR_SIZE
                val sPayBase = payloadOffset + s * PAYLOAD_SIZE
                val avail = (decryptedPayloads.size - sPayBase).coerceAtLeast(0)
                val copyLen = minOf(PAYLOAD_SIZE, avail)
                if (copyLen > 0) {
                    System.arraycopy(decryptedPayloads, sPayBase, out, sOutBase + HASH_SIZE, copyLen)
                }
                for (h in 0 until 31) {
                    sha1.reset()
                    sha1.update(out, sOutBase + HASH_SIZE + h * 0x400, 0x400)
                    sha1.digest(out, sOutBase + h * 20, 20)
                }
            }

            // 2. Compute H1 (8 sectors per subgroup) and H2 (up to 8 subgroups per cluster)
            Arrays.fill(h2Table, 0.toByte())
            for (sub in 0 until 8) {
                val subStart = sub * 8
                if (subStart >= nSectors) break
                val subEnd = minOf(subStart + 8, nSectors)
                Arrays.fill(h1Table, 0.toByte())

                for (idx in 0 until (subEnd - subStart)) {
                    val sBase = (subStart + idx) * SECTOR_SIZE
                    sha1.reset()
                    sha1.update(out, sBase, 0x26C)
                    sha1.digest(h1Table, idx * 20, 20)
                }

                for (idx in 0 until (subEnd - subStart)) {
                    val sBase = (subStart + idx) * SECTOR_SIZE
                    System.arraycopy(h1Table, 0, out, sBase + 0x280, h1Table.size)
                }

                sha1.reset()
                sha1.update(h1Table)
                sha1.digest(h2Table, sub * 20, 20)
            }

            for (s in 0 until nSectors) {
                val sBase = s * SECTOR_SIZE
                System.arraycopy(h2Table, 0, out, sBase + 0x340, h2Table.size)
            }

            // 3. Apply wia_except_list_t hash overrides before AES encryption
            for (ex in exceptions) {
                val secIdx = ex.offset / HASH_SIZE
                val inSecOff = ex.offset % HASH_SIZE
                if (secIdx in 0 until nSectors && inSecOff + 20 <= HASH_SIZE) {
                    System.arraycopy(ex.hash, 0, out, secIdx * SECTOR_SIZE + inSecOff, 20)
                }
            }

            // 4. AES-128-CBC encrypt hash table (0x000..0x3FF) and payload (0x400..0x7FFF)
            for (s in 0 until nSectors) {
                val sBase = s * SECTOR_SIZE
                aesCipher.init(Cipher.ENCRYPT_MODE, keySpec, zeroIv)
                aesCipher.doFinal(out, sBase, HASH_SIZE, encHashBuf, 0)
                System.arraycopy(encHashBuf, 0, out, sBase, HASH_SIZE)

                val dataIv = IvParameterSpec(out, sBase + 0x3D0, 16)
                aesCipher.init(Cipher.ENCRYPT_MODE, keySpec, dataIv)
                aesCipher.doFinal(out, sBase + HASH_SIZE, PAYLOAD_SIZE, encDataBuf, 0)
                System.arraycopy(encDataBuf, 0, out, sBase + HASH_SIZE, PAYLOAD_SIZE)
            }

            return out
        }
    }

    internal data class PartitionRegion(
        val id: Int,
        val key: ByteArray,
        val region: PartDataRegion,
    ) {
        val startOffset: Long get() = region.firstSector * SECTOR_SIZE
        val endOffset: Long get() = (region.firstSector + region.nSectors) * SECTOR_SIZE
    }

    private data class ParsedExceptionLists(
        val lists: List<List<ExceptionEntry>>,
        val nextOffset: Int,
    )

    internal data class DecodedPartGroup(
        val exceptLists: List<List<ExceptionEntry>>,
        val payload: ByteArray,
    )

    private fun parseExceptionLists(
        data: ByteArray,
        startOffset: Int,
        count: Int,
    ): ParsedExceptionLists? {
        var pos = startOffset
        val lists = ArrayList<List<ExceptionEntry>>(count)
        repeat(count) {
            if (pos + 2 > data.size) return null
            val nExcept = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            val neededBytes = nExcept.toLong() * 22L
            if (nExcept > MAX_EXCEPTIONS_PER_LIST || pos + neededBytes > data.size) return null
            val entries = ArrayList<ExceptionEntry>(nExcept)
            repeat(nExcept) {
                val exOff = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                val hash = data.copyOfRange(pos + 2, pos + 22)
                entries.add(ExceptionEntry(exOff, hash))
                pos += 22
            }
            lists.add(entries)
        }
        return ParsedExceptionLists(lists, pos)
    }

    private fun unpackRvzStream(
        packed: ByteArray,
        startOffset: Int,
        endOffset: Int,
        expectedOutSize: Int,
    ): ByteArray? {
        if (startOffset < 0 || endOffset > packed.size || startOffset > endOffset) return null
        val out = ByteArray(expectedOutSize)
        val buf = ByteBuffer.wrap(packed, startOffset, endOffset - startOffset).order(ByteOrder.BIG_ENDIAN)
        var outPos = 0
        val lfg = LaggedFibonacciGenerator()

        while (buf.hasRemaining() && outPos < expectedOutSize) {
            if (buf.remaining() < 4) return null
            val sizeField = buf.int
            val isLfg = (sizeField and Int.MIN_VALUE) != 0
            val blockSize = sizeField and 0x7FFFFFFF
            if (blockSize <= 0 || blockSize > expectedOutSize - outPos) return null

            if (isLfg) {
                if (buf.remaining() < LaggedFibonacciGenerator.SEED_SIZE * 4) return null
                val seed = IntArray(LaggedFibonacciGenerator.SEED_SIZE) { buf.int }
                lfg.initialize(seed)
                lfg.getBytes(blockSize, out, outPos)
            } else {
                if (buf.remaining() < blockSize) return null
                buf.get(out, outPos, blockSize)
            }
            outPos += blockSize
        }

        return if (outPos == expectedOutSize) out else null
    }

    private fun unpackRvzWholeStream(
        packed: ByteArray,
        startOffset: Int,
        endOffset: Int,
    ): ByteArray? {
        if (startOffset < 0 || endOffset > packed.size || startOffset > endOffset) return null
        val buf = ByteBuffer.wrap(packed, startOffset, endOffset - startOffset).order(ByteOrder.BIG_ENDIAN)
        val out = ByteArrayOutputStream(maxOf(1024, (endOffset - startOffset) * 2))
        val lfg = LaggedFibonacciGenerator()
        var scratch = ByteArray(0)

        while (buf.hasRemaining()) {
            if (buf.remaining() < 4) return null
            val sizeField = buf.int
            val isLfg = (sizeField and Int.MIN_VALUE) != 0
            val blockSize = sizeField and 0x7FFFFFFF
            if (blockSize <= 0 || blockSize > MAX_RVZ_UNPACK_OUTPUT) return null

            if (isLfg) {
                if (buf.remaining() < LaggedFibonacciGenerator.SEED_SIZE * 4) return null
                val seed = IntArray(LaggedFibonacciGenerator.SEED_SIZE) { buf.int }
                lfg.initialize(seed)
                if (scratch.size < blockSize) scratch = ByteArray(blockSize)
                lfg.getBytes(blockSize, scratch, 0)
                out.write(scratch, 0, blockSize)
            } else {
                if (buf.remaining() < blockSize) return null
                if (scratch.size < blockSize) scratch = ByteArray(blockSize)
                buf.get(scratch, 0, blockSize)
                out.write(scratch, 0, blockSize)
            }
            if (out.size() > MAX_RVZ_UNPACK_OUTPUT) return null
        }

        return out.toByteArray()
    }

    private fun decompressStream(
        compressed: ByteArray,
        compression: CompressionType,
        comprData: ByteArray,
        comprDataLen: Int,
        purgeExpectedSize: Int = compressed.size,
    ): ByteArray {
        return when (compression) {
            CompressionType.NONE -> compressed
            CompressionType.PURGE -> decompressPurge(compressed, 0, purgeExpectedSize)
            CompressionType.BZIP2 -> readStreamFully(BZip2CompressorInputStream(ByteArrayInputStream(compressed)))
            CompressionType.ZSTANDARD -> readStreamFully(ZstdInputStream(ByteArrayInputStream(compressed)))
            CompressionType.LZMA -> {
                val props = if (comprDataLen >= 5) comprData[0] else 0x5D.toByte()
                val dictSize = if (comprDataLen >= 5) {
                    ByteBuffer.wrap(comprData, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                } else {
                    1 shl 23
                }
                readStreamFully(LZMAInputStream(ByteArrayInputStream(compressed), -1L, props, dictSize))
            }
            CompressionType.LZMA2 -> {
                val dictSize = if (comprDataLen >= 1) {
                    val p = comprData[0].toInt() and 0x3F
                    if (p >= 40) LZMA2InputStream.DICT_SIZE_MAX else (2 or (p and 1)) shl (p / 2 + 11)
                } else {
                    1 shl 23
                }
                readStreamFully(LZMA2InputStream(ByteArrayInputStream(compressed), dictSize))
            }
        }
    }

    private fun decompressPurge(
        compressed: ByteArray,
        startOffset: Int,
        expectedSize: Int,
    ): ByteArray {
        val out = ByteArray(expectedSize)
        if (startOffset >= compressed.size) return out
        val buf = ByteBuffer.wrap(compressed, startOffset, compressed.size - startOffset).order(ByteOrder.BIG_ENDIAN)
        while (buf.remaining() >= 8) {
            val offset = buf.int
            val len = buf.int
            if (len <= 0 || offset < 0 || offset + len > expectedSize || buf.remaining() < len) break
            buf.get(out, offset, len)
        }
        return out
    }

    private fun readStreamFully(stream: InputStream): ByteArray {
        val baos = ByteArrayOutputStream(32 * 1024)
        val buffer = ByteArray(32 * 1024)
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) baos.write(buffer, 0, read)
            }
        }
        return baos.toByteArray()
    }

    companion object {
        const val SECTOR_SIZE = 0x8000
        const val HASH_SIZE = 0x400
        const val PAYLOAD_SIZE = 0x7C00
        const val SECTORS_PER_CLUSTER = 64
        const val CLUSTER_BYTES = SECTORS_PER_CLUSTER * SECTOR_SIZE // 0x200000 = 2 MiB
        private const val PREFETCH_CLUSTER_COUNT = 4
        private const val MAX_EXCEPTIONS_PER_LIST = 65535
        private const val MAX_RVZ_UNPACK_OUTPUT = 64 * 1024 * 1024 // 64 MiB safety cap
    }
}
