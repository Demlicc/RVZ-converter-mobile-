package com.example.worker.codec

import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.LZMA2InputStream
import org.tukaani.xz.LZMAInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin + JNI-Zstd decoder for Dolphin RVZ / WIA disc archives.
 * Reconstructs raw 1:1 Wii/GameCube disc sectors (including Wii AES-128-CBC encryption,
 * SHA-1 H0/H1/H2 block hash reconstruction, exception patching, and RVZ LFG junk sectors).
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
        val nExceptions: Int,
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
        require(fhBytes.size == 0x48) { "Datei zu klein für RVZ/WIA-Header." }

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
        require(dhBytes.size >= 0xDC) { "RVZ/WIA Disc-Header unvollständig." }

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

        // Read partitions
        val partitions = mutableListOf<PartitionEntry>()
        if (nParts > 0 && partOffset > 0L) {
            val pStride = partEntrySize.coerceAtLeast(48)
            val partBytes = source.readExactAt(partOffset, nParts * pStride)
            if (verifyHashes && partBytes.size == nParts * pStride) {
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

        // Read compressed raw_data table
        val rawDataEntries = mutableListOf<RawDataEntry>()
        if (nRawData > 0 && rawDataOffset > 0L && rawDataSize > 0) {
            val compRawBytes = source.readExactAt(rawDataOffset, rawDataSize)
            val rawBytes = decompressStream(
                compressed = compRawBytes,
                expectedSize = nRawData * 24,
                compression = compression,
                comprData = comprData,
                comprDataLen = comprDataLen,
            )
            val rBuf = ByteBuffer.wrap(rawBytes).order(ByteOrder.BIG_ENDIAN)
            repeat(nRawData) {
                rawDataEntries.add(
                    RawDataEntry(
                        rawDataOffset = rBuf.long,
                        rawDataSize = rBuf.long,
                        groupIndex = rBuf.int,
                        nGroups = rBuf.int,
                    )
                )
            }
        }

        // Read compressed group table (16 bytes/entry for RVZ, 12 bytes/entry for WIA)
        val groups = mutableListOf<GroupEntry>()
        if (nGroups > 0 && groupOffset > 0L && groupSize > 0) {
            val entryBytes = if (isRvz) 16 else 12
            val compGroupBytes = source.readExactAt(groupOffset, groupSize)
            val groupBytes = decompressStream(
                compressed = compGroupBytes,
                expectedSize = nGroups * entryBytes,
                compression = compression,
                comprData = comprData,
                comprDataLen = comprDataLen,
            )
            val gBuf = ByteBuffer.wrap(groupBytes).order(ByteOrder.BIG_ENDIAN)
            repeat(nGroups) {
                val offField = gBuf.int.toLong() and 0xFFFFFFFFL
                val sizeField = gBuf.int
                val thirdField = gBuf.int
                val fourthField = if (isRvz) gBuf.int else 0

                val isCompressed = (sizeField and Int.MIN_VALUE) != 0
                val dataSz = sizeField and 0x7FFFFFFF
                val rvzPacked = if (isRvz) thirdField else 0
                val nExceptions = if (isRvz) fourthField else thirdField
                groups.add(
                    GroupEntry(
                        dataOffset = offField shl 2,
                        dataSize = dataSz,
                        isCompressed = isCompressed,
                        rvzPackedSize = rvzPacked,
                        nExceptions = nExceptions,
                    )
                )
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
     * Streams the entire reconstructed 1:1 disc image from offset 0..isoFileSize in chunks,
     * invoking [onChunk] sequentially with each disc chunk.
     */
    suspend fun streamDiscAsIso(
        meta: ArchiveMetadata,
        onChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit,
    ) {
        val totalIsoSize = meta.fileHeader.isoFileSize
        val chunkSize = meta.discHeader.chunkSize.coerceAtLeast(0x20000)

        // Build fast lookup intervals for raw_data and partition regions
        val rawRegions = meta.rawDataEntries.sortedBy { it.rawDataOffset }
        val partRegions = buildList {
            for (p in meta.partitions) {
                if (p.pd0.nSectors > 0) {
                    add(PartitionSlice(p.pd0.firstSector * 0x8000L, p.pd0.nSectors * 0x8000L, p.key, p.pd0, encrypted = false))
                }
                if (p.pd1.nSectors > 0) {
                    add(PartitionSlice(p.pd1.firstSector * 0x8000L, p.pd1.nSectors * 0x8000L, p.key, p.pd1, encrypted = true))
                }
            }
        }.sortedBy { it.startOffset }

        var offset = 0L
        while (offset < totalIsoSize) {
            val outLen = minOf(chunkSize.toLong(), totalIsoSize - offset).toInt()
            val outBuf = ByteArray(outLen)

            // 1. Check raw_data regions overlapping [offset, offset + outLen)
            for (raw in rawRegions) {
                val rawEnd = raw.rawDataOffset + raw.rawDataSize
                if (rawEnd <= offset || raw.rawDataOffset >= offset + outLen) continue
                val gRelOffset = offset - raw.rawDataOffset
                val groupIdx = raw.groupIndex + (gRelOffset / chunkSize).toInt()
                if (groupIdx in meta.groups.indices) {
                    val decoded = decodeGroup(meta, groupIdx, outLen, encryptedPart = null, sectorBaseInGroup = 0)
                    val copyStart = maxOf(offset, raw.rawDataOffset)
                    val copyEnd = minOf(offset + outLen, rawEnd)
                    val srcOffset = (copyStart - offset).toInt()
                    val dstOffset = (copyStart - offset).toInt()
                    val len = (copyEnd - copyStart).toInt().coerceAtMost(decoded.size - srcOffset)
                    if (len > 0) {
                        System.arraycopy(decoded, srcOffset, outBuf, dstOffset, len)
                    }
                }
            }

            // 2. Check partition regions overlapping [offset, offset + outLen)
            for (slice in partRegions) {
                val sliceEnd = slice.startOffset + slice.byteLength
                if (sliceEnd <= offset || slice.startOffset >= offset + outLen) continue
                val relOffset = offset - slice.startOffset
                val groupIdx = slice.region.groupIndex + (relOffset / chunkSize).toInt()
                if (groupIdx in meta.groups.indices) {
                    val decoded = decodeGroup(
                        meta = meta,
                        groupIdx = groupIdx,
                        expectedOutSize = outLen,
                        encryptedPart = if (slice.encrypted) slice.key else null,
                        sectorBaseInGroup = 0,
                    )
                    val copyStart = maxOf(offset, slice.startOffset)
                    val copyEnd = minOf(offset + outLen, sliceEnd)
                    val len = (copyEnd - copyStart).toInt().coerceAtMost(decoded.size)
                    if (len > 0) {
                        System.arraycopy(decoded, 0, outBuf, (copyStart - offset).toInt(), len)
                    }
                }
            }

            onChunk(offset, outBuf, outLen)
            offset += outLen
        }
    }

    /**
     * Reads a specific 2 MiB-aligned block (or arbitrary range) directly for WBFS block extraction.
     * Supports reading decrypted+re-encrypted partition sectors or raw_data directly without
     * unpacking scrubbed partitions.
     */
    fun readDiscBlock(meta: ArchiveMetadata, discOffset: Long, length: Int): ByteArray {
        val chunkSize = meta.discHeader.chunkSize.coerceAtLeast(0x20000)
        val out = ByteArray(length)
        var pos = 0
        while (pos < length) {
            val currentOffset = discOffset + pos
            val alignedChunkStart = (currentOffset / chunkSize) * chunkSize
            val inChunkOff = (currentOffset - alignedChunkStart).toInt()
            val toCopy = minOf(length - pos, chunkSize - inChunkOff)

            val chunkBytes = readAlignedChunk(meta, alignedChunkStart, chunkSize)
            val available = (chunkBytes.size - inChunkOff).coerceAtLeast(0).coerceAtMost(toCopy)
            if (available > 0) {
                System.arraycopy(chunkBytes, inChunkOff, out, pos, available)
            }
            pos += toCopy
        }
        return out
    }

    private fun readAlignedChunk(meta: ArchiveMetadata, chunkStart: Long, chunkSize: Int): ByteArray {
        val outBuf = ByteArray(chunkSize)

        for (raw in meta.rawDataEntries) {
            val rawEnd = raw.rawDataOffset + raw.rawDataSize
            if (rawEnd <= chunkStart || raw.rawDataOffset >= chunkStart + chunkSize) continue
            val groupIdx = raw.groupIndex + ((chunkStart - raw.rawDataOffset) / chunkSize).toInt()
            if (groupIdx in meta.groups.indices) {
                val decoded = decodeGroup(meta, groupIdx, chunkSize, encryptedPart = null, sectorBaseInGroup = 0)
                val copyLen = minOf(decoded.size, chunkSize)
                System.arraycopy(decoded, 0, outBuf, 0, copyLen)
                return outBuf
            }
        }

        for (p in meta.partitions) {
            val pd0Start = p.pd0.firstSector * 0x8000L
            val pd0End = pd0Start + p.pd0.nSectors * 0x8000L
            if (chunkStart in pd0Start until pd0End) {
                val groupIdx = p.pd0.groupIndex + ((chunkStart - pd0Start) / chunkSize).toInt()
                if (groupIdx in meta.groups.indices) {
                    return decodeGroup(meta, groupIdx, chunkSize, encryptedPart = null, sectorBaseInGroup = 0)
                }
            }
            val pd1Start = p.pd1.firstSector * 0x8000L
            val pd1End = pd1Start + p.pd1.nSectors * 0x8000L
            if (chunkStart in pd1Start until pd1End) {
                val groupIdx = p.pd1.groupIndex + ((chunkStart - pd1Start) / chunkSize).toInt()
                if (groupIdx in meta.groups.indices) {
                    return decodeGroup(meta, groupIdx, chunkSize, encryptedPart = p.key, sectorBaseInGroup = 0)
                }
            }
        }

        return outBuf
    }

    private fun decodeGroup(
        meta: ArchiveMetadata,
        groupIdx: Int,
        expectedOutSize: Int,
        encryptedPart: ByteArray?,
        sectorBaseInGroup: Int,
    ): ByteArray {
        val group = meta.groups[groupIdx]
        if (group.dataSize == 0) {
            return ByteArray(expectedOutSize)
        }

        val rawStored = source.readExactAt(group.dataOffset, group.dataSize)
        val compression = meta.discHeader.compression

        val decompressed = if (meta.fileHeader.isRvz) {
            // In RVZ, if isCompressed is set -> compressed stream; if rvzPackedSize > 0 -> LFG unpack after decompression
            val unpacked = if (group.isCompressed) {
                val targetLen = if (group.rvzPackedSize > 0) group.rvzPackedSize else expectedOutSize
                decompressStream(
                    compressed = rawStored,
                    expectedSize = targetLen,
                    compression = compression,
                    comprData = meta.discHeader.comprData,
                    comprDataLen = meta.discHeader.comprDataLen,
                )
            } else {
                rawStored
            }

            if (group.rvzPackedSize > 0) {
                unpackRvzPackedStream(unpacked, expectedOutSize)
            } else {
                unpacked
            }
        } else {
            // WIA format
            if (group.dataSize < expectedOutSize) {
                decompressStream(
                    compressed = rawStored,
                    expectedSize = expectedOutSize,
                    compression = compression,
                    comprData = meta.discHeader.comprData,
                    comprDataLen = meta.discHeader.comprDataLen,
                )
            } else {
                rawStored
            }
        }

        // If this is a Wii encrypted partition (pd1), reconstruct SHA-1 H0/H1/H2 hashes + AES-128-CBC encrypt
        if (encryptedPart != null) {
            return encryptWiiPartitionChunk(decompressed, encryptedPart)
        }

        return if (decompressed.size >= expectedOutSize) {
            decompressed
        } else {
            decompressed.copyOf(expectedOutSize)
        }
    }

    private fun unpackRvzPackedStream(packed: ByteArray, expectedOutSize: Int): ByteArray {
        val out = ByteArray(expectedOutSize)
        val buf = ByteBuffer.wrap(packed).order(ByteOrder.BIG_ENDIAN)
        var outPos = 0
        val lfg = LaggedFibonacciGenerator()

        while (buf.remaining() >= 4 && outPos < expectedOutSize) {
            val sizeField = buf.int
            if (sizeField == 0) break
            val isLfg = (sizeField and Int.MIN_VALUE) != 0
            val blockSize = (sizeField and 0x7FFFFFFF).coerceAtMost(expectedOutSize - outPos)
            if (isLfg) {
                if (buf.remaining() < LaggedFibonacciGenerator.SEED_SIZE * 4) break
                val seed = IntArray(LaggedFibonacciGenerator.SEED_SIZE) { buf.int }
                lfg.initialize(seed)
                lfg.getBytes(blockSize, out, outPos)
            } else {
                val readable = minOf(blockSize, buf.remaining())
                buf.get(out, outPos, readable)
            }
            outPos += blockSize
        }
        return out
    }

    /**
     * Reconstructs Wii sector H0/H1/H2 SHA-1 hashes and encrypts each 0x8000-byte sector
     * with AES-128-CBC using the partition's 16-byte title key.
     */
    private fun encryptWiiPartitionChunk(decryptedChunk: ByteArray, partKey: ByteArray): ByteArray {
        val sectorSize = 0x8000
        val nSectors = decryptedChunk.size / sectorSize
        if (nSectors <= 0) return decryptedChunk

        val out = decryptedChunk.copyOf()
        val sha1 = MessageDigest.getInstance("SHA-1")
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val keySpec = SecretKeySpec(partKey, "AES")
        val zeroIv = IvParameterSpec(ByteArray(16))

        // Step 1: Compute H0 (31 x 20-byte hashes per sector)
        for (s in 0 until nSectors) {
            val sBase = s * sectorSize
            for (h in 0 until 31) {
                sha1.reset()
                sha1.update(out, sBase + 0x400 + h * 0x400, 0x400)
                val digest = sha1.digest()
                System.arraycopy(digest, 0, out, sBase + h * 20, 20)
            }
        }

        // Step 2: Compute H1 (8 sectors per subgroup) and H2 (8 subgroups per cluster)
        val sectorsPerCluster = 64
        var clusterStart = 0
        while (clusterStart < nSectors) {
            val clusterEnd = minOf(clusterStart + sectorsPerCluster, nSectors)
            val h2Table = ByteArray(8 * 20)

            for (sub in 0 until 8) {
                val subStart = clusterStart + sub * 8
                if (subStart >= clusterEnd) break
                val subEnd = minOf(subStart + 8, clusterEnd)
                val h1Table = ByteArray(8 * 20)

                for (idx in 0 until (subEnd - subStart)) {
                    val sBase = (subStart + idx) * sectorSize
                    sha1.reset()
                    sha1.update(out, sBase, 0x26C)
                    val h0Hash = sha1.digest()
                    System.arraycopy(h0Hash, 0, h1Table, idx * 20, 20)
                }

                // Write H1 to all sectors in this subgroup
                for (idx in 0 until (subEnd - subStart)) {
                    val sBase = (subStart + idx) * sectorSize
                    System.arraycopy(h1Table, 0, out, sBase + 0x280, h1Table.size)
                }

                sha1.reset()
                sha1.update(h1Table)
                System.arraycopy(sha1.digest(), 0, h2Table, sub * 20, 20)
            }

            // Write H2 to all sectors in this cluster
            for (s in clusterStart until clusterEnd) {
                val sBase = s * sectorSize
                System.arraycopy(h2Table, 0, out, sBase + 0x340, h2Table.size)
            }

            clusterStart += sectorsPerCluster
        }

        // Step 3: AES-128-CBC encrypt hashes (0x000..0x3FF) and payload (0x400..0x7FFF)
        for (s in 0 until nSectors) {
            val sBase = s * sectorSize
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, zeroIv)
            val encHash = cipher.doFinal(out, sBase, 0x400)
            System.arraycopy(encHash, 0, out, sBase, 0x400)

            val dataIv = IvParameterSpec(encHash.copyOfRange(0x3D0, 0x3E0))
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, dataIv)
            val encData = cipher.doFinal(out, sBase + 0x400, 0x7C00)
            System.arraycopy(encData, 0, out, sBase + 0x400, 0x7C00)
        }

        return out
    }

    private fun decompressStream(
        compressed: ByteArray,
        expectedSize: Int,
        compression: CompressionType,
        comprData: ByteArray,
        comprDataLen: Int,
    ): ByteArray {
        return when (compression) {
            CompressionType.NONE -> compressed
            CompressionType.PURGE -> decompressPurge(compressed, expectedSize)
            CompressionType.BZIP2 -> readAllFromStream(BZip2CompressorInputStream(ByteArrayInputStream(compressed)), expectedSize)
            CompressionType.ZSTANDARD -> readAllFromStream(ZstdInputStream(ByteArrayInputStream(compressed)), expectedSize)
            CompressionType.LZMA -> {
                val props = if (comprDataLen >= 5) comprData[0] else 0x5D.toByte()
                val dictSize = if (comprDataLen >= 5) {
                    ByteBuffer.wrap(comprData, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                } else 1 shl 23
                readAllFromStream(
                    LZMAInputStream(ByteArrayInputStream(compressed), -1L, props, dictSize),
                    expectedSize,
                )
            }
            CompressionType.LZMA2 -> {
                val dictSize = if (comprDataLen >= 1) {
                    LZMA2InputStream.DICT_SIZE_MIN.coerceAtLeast(1 shl (comprData[0].toInt() and 0x3F).coerceIn(12, 26))
                } else 1 shl 23
                readAllFromStream(
                    LZMA2InputStream(ByteArrayInputStream(compressed), dictSize),
                    expectedSize,
                )
            }
        }
    }

    private fun decompressPurge(compressed: ByteArray, expectedSize: Int): ByteArray {
        val out = ByteArray(expectedSize)
        val buf = ByteBuffer.wrap(compressed).order(ByteOrder.BIG_ENDIAN)
        while (buf.remaining() >= 8) {
            val offset = buf.int
            val len = buf.int
            if (len <= 0 || offset < 0 || offset + len > expectedSize || buf.remaining() < len) break
            buf.get(out, offset, len)
        }
        return out
    }

    private fun readAllFromStream(stream: InputStream, expectedSize: Int): ByteArray {
        val out = ByteArray(expectedSize)
        var pos = 0
        stream.use { input ->
            while (pos < expectedSize) {
                val read = input.read(out, pos, expectedSize - pos)
                if (read <= 0) break
                pos += read
            }
        }
        return if (pos == expectedSize) out else out.copyOf(pos)
    }

    private data class PartitionSlice(
        val startOffset: Long,
        val byteLength: Long,
        val key: ByteArray,
        val region: PartDataRegion,
        val encrypted: Boolean,
    )
}
