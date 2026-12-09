package com.example

import com.example.model.ConversionOptions
import com.example.model.DiscRegion
import com.example.model.TargetFormat
import com.example.worker.CliCommandBuilder
import com.example.worker.PreviewDiscCatalog
import com.example.worker.WiiDiscHeaderParser
import com.example.worker.codec.ByteArraySeekableSource
import com.example.worker.codec.RvzWiaDecoder
import com.example.worker.codec.WbfsCodec
import com.github.luben.zstd.Zstd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class DiscParserAndCliTest {

    @Test
    fun `parse RVZ binary header extracts game id title region and iso size`() {
        val bytes = ByteArray(256)
        bytes[0] = 'R'.code.toByte()
        bytes[1] = 'V'.code.toByte()
        bytes[2] = 'Z'.code.toByte()
        bytes[3] = 0x01
        // iso_file_size at 0x24 = 4_699_979_776L
        ByteBuffer.wrap(bytes, 0x24, 8).order(ByteOrder.BIG_ENDIAN).putLong(4_699_979_776L)
        // Compression type = 5 (Zstandard) at 0x4C
        bytes[0x4F] = 5
        // Game ID at 0x58 ("SMNP01")
        "SMNP01".toByteArray().copyInto(bytes, 0x58)
        // Game Title at 0x78 ("New Super Mario Bros. Wii")
        "New Super Mario Bros. Wii".toByteArray().copyInto(bytes, 0x78)

        val item = WiiDiscHeaderParser.inspectHeaderBytes(
            bytes = bytes,
            bytesRead = bytes.size,
            fileName = "nsmbw.rvz",
            fileSize = 1_500_000_000L,
        )

        assertEquals("SMNP01", item.gameId)
        assertEquals("New Super Mario Bros. Wii", item.gameTitle)
        assertEquals(DiscRegion.PAL, item.region)
        assertEquals(4_699_979_776L, item.estimatedIsoBytes)
        assertTrue(item.compressionInfo.contains("Zstandard"))
    }

    @Test
    fun `cli builder generates wit split command for dual layer wbfs`() {
        val brawl = PreviewDiscCatalog.loadSampleBatch().first { it.gameId == "RSBP01" }
        val options = ConversionOptions(
            targetFormat = TargetFormat.WBFS,
            targetFolderLabel = "WiiUSB",
            enableFat32Split = true,
            verifyIntegrity = true,
            scrubUpdatePartition = true,
        )

        val cmd = CliCommandBuilder.buildCommandPreview(brawl, options)
        val outFiles = CliCommandBuilder.buildOutputFileNames(brawl, options)

        assertTrue(cmd.contains("dolphin-tool convert"))
        assertTrue(cmd.contains("wit copy"))
        assertTrue(cmd.contains("--split --split-size 4G"))
        assertTrue(cmd.contains("--psel data"))
        assertEquals(
            listOf("Super Smash Bros. Brawl [RSBP01].wbfs", "Super Smash Bros. Brawl [RSBP01].wbf1"),
            outFiles,
        )
    }

    @Test
    fun `cli builder generates dolphin-tool iso command`() {
        val mkw = PreviewDiscCatalog.loadSampleBatch().first { it.gameId == "RMCP01" }
        val options = ConversionOptions(
            targetFormat = TargetFormat.ISO,
            targetFolderLabel = "Exports",
            verifyIntegrity = true,
        )

        val cmd = CliCommandBuilder.buildCommandPreview(mkw, options)
        val outFiles = CliCommandBuilder.buildOutputFileNames(mkw, options)

        assertTrue(cmd.contains("dolphin-tool convert"))
        assertTrue(cmd.contains("-f iso"))
        assertTrue(cmd.contains("--verify"))
        assertEquals(listOf("Mario Kart Wii (Europe) [RMCP01].iso"), outFiles)
    }

    @Test
    fun `real RVZ zstd archive decodes to ISO and encodes to WBFS and back`() = runBlocking {
        // Build a real synthetic 2 MiB disc chunk with Wii Game ID & magic
        val chunkSize = 0x20000 // 128 KiB
        val isoSize = chunkSize.toLong()
        val discChunk = ByteArray(chunkSize) { (it % 251).toByte() }
        "RMCP01".toByteArray().copyInto(discChunk, 0x00)
        discChunk[0x18] = 0x5D.toByte()
        discChunk[0x19] = 0x1C.toByte()
        discChunk[0x1A] = 0x9E.toByte()
        discChunk[0x1B] = 0xA3.toByte()
        "Mario Kart Wii\u0000".toByteArray().copyInto(discChunk, 0x20)

        val compressedChunk = Zstd.compress(discChunk, 3)

        // Offset layout (aligned to 4 bytes for RVZ data_off >> 2)
        val fileHeadSize = 0x48
        val discHeadSize = 0xDC
        val groupDataOffset = (fileHeadSize + discHeadSize + 3) and 3.inv() // 0x124

        // raw_data table (1 entry = 24 bytes), compressed with zstd
        val rawDataUncomp = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(0L)
            putLong(isoSize)
            putInt(0)
            putInt(1)
        }.array()
        val rawDataComp = Zstd.compress(rawDataUncomp, 3)

        // rvz_group_t (1 entry = 16 bytes), compressed with zstd
        val groupTableUncomp = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(groupDataOffset ushr 2)
            putInt(compressedChunk.size or Int.MIN_VALUE) // compressed bit set
            putInt(0) // rvzPackedSize = 0 (direct zstd chunk)
            putInt(0) // nExceptions = 0
        }.array()
        val groupTableComp = Zstd.compress(groupTableUncomp, 3)

        val rawDataTableOffset = (groupDataOffset + compressedChunk.size + 3) and 3.inv()
        val groupTableOffset = (rawDataTableOffset + rawDataComp.size + 3) and 3.inv()
        val totalFileSize = groupTableOffset + groupTableComp.size

        // Build wia_disc_t (0xDC bytes)
        val discHeadBytes = ByteArray(discHeadSize)
        ByteBuffer.wrap(discHeadBytes).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(2) // Wii
            putInt(5) // Zstandard
            putInt(3) // level
            putInt(chunkSize)
            put(discChunk.copyOfRange(0, 0x80))
            putInt(0) // n_part
            putInt(48)
            putLong(0L)
            put(ByteArray(20))
            putInt(1) // n_raw_data
            putLong(rawDataTableOffset.toLong())
            putInt(rawDataComp.size)
            putInt(1) // n_groups
            putLong(groupTableOffset.toLong())
            putInt(groupTableComp.size)
            put(0.toByte())
            put(ByteArray(7))
        }

        val sha1 = MessageDigest.getInstance("SHA-1")
        val discHash = sha1.digest(discHeadBytes)

        // Build wia_file_head_t (0x48 bytes)
        val fileHeadBytes = ByteArray(fileHeadSize)
        ByteBuffer.wrap(fileHeadBytes).order(ByteOrder.BIG_ENDIAN).apply {
            put('R'.code.toByte()); put('V'.code.toByte()); put('Z'.code.toByte()); put(0x01.toByte())
            putInt(0x01000000)
            putInt(0x01000000)
            putInt(discHeadSize)
            put(discHash)
            putLong(isoSize)
            putLong(totalFileSize.toLong())
        }
        val fhHash = sha1.digest(fileHeadBytes.copyOfRange(0, 0x34))
        System.arraycopy(fhHash, 0, fileHeadBytes, 0x34, 20)

        // Assemble full RVZ binary
        val rvzBinary = ByteArray(totalFileSize)
        System.arraycopy(fileHeadBytes, 0, rvzBinary, 0, fileHeadBytes.size)
        System.arraycopy(discHeadBytes, 0, rvzBinary, fileHeadSize, discHeadBytes.size)
        System.arraycopy(compressedChunk, 0, rvzBinary, groupDataOffset, compressedChunk.size)
        System.arraycopy(rawDataComp, 0, rvzBinary, rawDataTableOffset, rawDataComp.size)
        System.arraycopy(groupTableComp, 0, rvzBinary, groupTableOffset, groupTableComp.size)

        // 1. Decode RVZ -> ISO bytes and verify SHA-1 + exact byte reconstruction
        val decoder = RvzWiaDecoder(ByteArraySeekableSource(rvzBinary))
        val meta = decoder.readAndVerifyArchive(verifyHashes = true)
        assertTrue(meta.headerIntegrityVerified)

        val reconstructedIso = ByteArrayOutputStream()
        decoder.streamDiscAsIso(meta) { _, bytes, len ->
            reconstructedIso.write(bytes, 0, len)
        }
        assertArrayEquals(discChunk, reconstructedIso.toByteArray())

        // 2. Encode decoded disc -> WBFS container (with CRC32) and verify WBFS magic + sector count
        val wbfsOut = ByteArrayOutputStream()
        val sink = object : WbfsCodec.SplitOutputSink {
            override fun openNextPart(partIndex: Int): OutputStream = wbfsOut
            override fun close() = Unit
        }
        val wbfsResult = WbfsCodec.writeWbfsContainer(
            isoFileSize = isoSize,
            discHeader256 = discChunk.copyOf(0x100),
            keptBlockIndices = listOf(0),
            enableFat32Split = false,
            verifyCrc32 = true,
            readBlock = { _, _ -> discChunk.copyOf(WbfsCodec.WBFS_SECTOR_SIZE) },
            sink = sink,
            onProgress = { _, _, _, _ -> },
        )
        val wbfsBytes = wbfsOut.toByteArray()
        assertEquals('W'.code.toByte(), wbfsBytes[0])
        assertEquals('B'.code.toByte(), wbfsBytes[1])
        assertEquals('F'.code.toByte(), wbfsBytes[2])
        assertEquals('S'.code.toByte(), wbfsBytes[3])
        assertEquals(1, wbfsResult.partCount)
        assertEquals(2L * WbfsCodec.WBFS_SECTOR_SIZE, wbfsResult.totalBytesWritten)
    }
}
