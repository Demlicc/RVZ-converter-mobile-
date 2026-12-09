package com.example

import com.example.model.ConversionOptions
import com.example.model.DiscRegion
import com.example.model.TargetFormat
import com.example.worker.CliCommandBuilder
import com.example.worker.PreviewDiscCatalog
import com.example.worker.WiiDiscHeaderParser
import com.example.worker.codec.ByteArraySeekableSource
import com.example.worker.codec.LaggedFibonacciGenerator
import com.example.worker.codec.RvzWiaDecoder
import com.github.luben.zstd.Zstd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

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
    fun `real RVZ zstd archive with 12-byte rvz_group_t decodes to ISO`() = runBlocking {
        // Test real Dolphin RVZ raw_data[0] behavior: raw_data_off = 0x80, raw_data_size = 0x4FF80 (total 0x50000 bytes across 3 128-KiB groups)
        val chunkSize = 0x20000 // 128 KiB
        val isoSize = 0x50000L // 320 KiB
        val discData = ByteArray(isoSize.toInt()) { (it % 251).toByte() }
        "RMCP01".toByteArray().copyInto(discData, 0x00)
        discData[0x18] = 0x5D.toByte()
        discData[0x19] = 0x1C.toByte()
        discData[0x1A] = 0x9E.toByte()
        discData[0x1B] = 0xA3.toByte()
        "Mario Kart Wii\u0000".toByteArray().copyInto(discData, 0x20)

        val chunk0Comp = Zstd.compress(discData.copyOfRange(0x00000, 0x20000), 3)
        val chunk1Comp = Zstd.compress(discData.copyOfRange(0x20000, 0x40000), 3)
        val chunk2Comp = Zstd.compress(discData.copyOfRange(0x40000, 0x50000), 3)

        val fileHeadSize = 0x48
        val discHeadSize = 0xDC
        val g0Off = (fileHeadSize + discHeadSize + 3) and 3.inv()
        val g1Off = (g0Off + chunk0Comp.size + 3) and 3.inv()
        val g2Off = (g1Off + chunk1Comp.size + 3) and 3.inv()

        // raw_data table (1 entry = 24 bytes): raw_data_off = 0x80, raw_data_size = 0x4FF80
        val rawDataUncomp = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(0x80L)
            putLong(0x4FF80L)
            putInt(0)
            putInt(3)
        }.array()
        val rawDataComp = Zstd.compress(rawDataUncomp, 3)

        // rvz_group_t (3 entries x 12 bytes = 36 bytes)
        val groupTableUncomp = ByteBuffer.allocate(3 * 12).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(g0Off ushr 2); putInt(chunk0Comp.size or Int.MIN_VALUE); putInt(0)
            putInt(g1Off ushr 2); putInt(chunk1Comp.size or Int.MIN_VALUE); putInt(0)
            putInt(g2Off ushr 2); putInt(chunk2Comp.size or Int.MIN_VALUE); putInt(0)
        }.array()
        val groupTableComp = Zstd.compress(groupTableUncomp, 3)

        val rawDataTableOffset = (g2Off + chunk2Comp.size + 3) and 3.inv()
        val groupTableOffset = (rawDataTableOffset + rawDataComp.size + 3) and 3.inv()
        val totalFileSize = groupTableOffset + groupTableComp.size

        val discHeadBytes = ByteArray(discHeadSize)
        ByteBuffer.wrap(discHeadBytes).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(2) // Wii
            putInt(5) // Zstandard
            putInt(3)
            putInt(chunkSize)
            put(discData.copyOfRange(0, 0x80))
            putInt(0) // n_part
            putInt(48)
            putLong(0L)
            put(ByteArray(20))
            putInt(1) // n_raw_data
            putLong(rawDataTableOffset.toLong())
            putInt(rawDataComp.size)
            putInt(3) // n_groups
            putLong(groupTableOffset.toLong())
            putInt(groupTableComp.size)
            put(0.toByte())
            put(ByteArray(7))
        }

        val sha1 = MessageDigest.getInstance("SHA-1")
        val discHash = sha1.digest(discHeadBytes)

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

        val rvzBinary = ByteArray(totalFileSize).apply {
            fileHeadBytes.copyInto(this, 0)
            discHeadBytes.copyInto(this, fileHeadSize)
            chunk0Comp.copyInto(this, g0Off)
            chunk1Comp.copyInto(this, g1Off)
            chunk2Comp.copyInto(this, g2Off)
            rawDataComp.copyInto(this, rawDataTableOffset)
            groupTableComp.copyInto(this, groupTableOffset)
        }

        val decoder = RvzWiaDecoder(ByteArraySeekableSource(rvzBinary))
        val meta = decoder.readAndVerifyArchive(verifyHashes = true)
        assertTrue(meta.headerIntegrityVerified)

        val reconstructedIso = ByteArrayOutputStream()
        decoder.streamDiscAsIso(meta) { _, bytes, len ->
            reconstructedIso.write(bytes, 0, len)
        }
        assertArrayEquals(discData, reconstructedIso.toByteArray())
    }

    @Test
    fun `real Wii RVZ with 128 KiB chunks wia_part_t pd0 pd1 exceptions and LFG reconstructs encrypted AES partition`() = runBlocking {
        // Disc layout:
        //  - 0x00000..0x50000 (10 sectors): raw_data[0] (offset=0x80, size=0x4FF80) containing Wii partition table at 0x40000
        //  - 0x50000..0x70000 (4 sectors):  raw_data[1] unencrypted partition header (ticket/tmd/cert/H3; data_off=0x20000, data_size=16*0x8000)
        //  - 0x70000..0xB0000 (8 sectors):  part[0].pd0 (sectors 14..21, 2 RVZ 128-KiB groups)
        //  - 0xB0000..0xF0000 (8 sectors):  part[0].pd1 (sectors 22..29, 2 RVZ 128-KiB groups: first uses RVZPack LFG, second has exception hash override)
        val chunkSize = 0x20000 // 128 KiB (4 sectors/group)
        val isoSize = 0xF0000L // 960 KiB
        val partOffset = 0x50000L
        val partKey = ByteArray(16) { (it + 0x11).toByte() }

        // Build raw disc regions 0..0x70000
        val rawRegion0 = ByteArray(0x50000)
        "R8PP01".toByteArray().copyInto(rawRegion0, 0x00)
        rawRegion0[0x18] = 0x5D.toByte(); rawRegion0[0x19] = 0x1C.toByte()
        rawRegion0[0x1A] = 0x9E.toByte(); rawRegion0[0x1B] = 0xA3.toByte()
        "SUPER PAPER MARIO\u0000".toByteArray().copyInto(rawRegion0, 0x20)
        // Partition table 0 at 0x40000: count = 1, entries offset = 0x40020 >> 2
        ByteBuffer.wrap(rawRegion0, 0x40000, 8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1)
            putInt(0x40020 ushr 2)
        }
        // Entry 0 at 0x40020: offset = 0x50000 >> 2, type = 0 (DATA)
        ByteBuffer.wrap(rawRegion0, 0x40020, 8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(partOffset.toInt() ushr 2)
            putInt(0)
        }

        val rawRegion1 = ByteArray(0x20000)
        ByteBuffer.wrap(rawRegion1, 0x2B4, 12).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0x10000 ushr 2) // tmdOff
            putInt(0x20000 ushr 2) // dataOff
            putInt((16 * 0x8000) ushr 2) // dataSize = 16 encrypted sectors
        }

        // Partition decrypted payloads: 16 sectors * 0x7C00 bytes
        val pd0g0Payload = ByteArray(4 * 0x7C00) { ((it * 7) and 0xFF).toByte() }
        val pd0g1Payload = ByteArray(4 * 0x7C00) { ((it * 13 + 5) and 0xFF).toByte() }

        // pd1 group 0: generated by LFG seed
        val lfgSeed = IntArray(LaggedFibonacciGenerator.SEED_SIZE) { (0x12345678 + it * 977) }
        val lfg = LaggedFibonacciGenerator().apply { initialize(lfgSeed) }
        val pd1g0Payload = ByteArray(4 * 0x7C00)
        lfg.getBytes(pd1g0Payload.size, pd1g0Payload, 0)

        // pd1 group 1: literal payload + custom 20-byte exception hash at hash offset 0x000 (sector 0 H0[0])
        val pd1g1Payload = ByteArray(4 * 0x7C00) { ((it * 3 + 19) and 0xFF).toByte() }
        val customExHash = ByteArray(20) { (0xA0 + it).toByte() }

        fun makeUnpackedPartGroup(payload: ByteArray, exOffset: Int? = null, exHash: ByteArray? = null): ByteArray {
            val out = ByteArrayOutputStream()
            if (exOffset != null && exHash != null) {
                out.write(0); out.write(1) // n_exceptions = 1
                out.write((exOffset ushr 8) and 0xFF); out.write(exOffset and 0xFF)
                out.write(exHash)
            } else {
                out.write(0); out.write(0) // n_exceptions = 0
            }
            out.write(payload)
            return out.toByteArray()
        }

        fun makeRvzPackedLfgGroup(lfgByteCount: Int, seed: IntArray): ByteArray {
            val buf = ByteBuffer.allocate(4 + 2 + 4 + seed.size * 4).order(ByteOrder.BIG_ENDIAN)
            buf.putInt(2) // n_exceptions = 0 (2 literal bytes)
            buf.putShort(0)
            buf.putInt(lfgByteCount or Int.MIN_VALUE)
            seed.forEach { buf.putInt(it) }
            return buf.array()
        }

        // Encode all 8 groups (raw: 3 + 1, pd0: 2, pd1: 2)
        val groupDatas = mutableListOf<Triple<ByteArray, Boolean, Int>>() // (storedBytes, isCompressed, rvzPackedSize)
        groupDatas += Triple(Zstd.compress(rawRegion0.copyOfRange(0x00000, 0x20000), 3), true, 0)
        groupDatas += Triple(Zstd.compress(rawRegion0.copyOfRange(0x20000, 0x40000), 3), true, 0)
        groupDatas += Triple(Zstd.compress(rawRegion0.copyOfRange(0x40000, 0x50000), 3), true, 0)
        groupDatas += Triple(Zstd.compress(rawRegion1, 3), true, 0)
        groupDatas += Triple(Zstd.compress(makeUnpackedPartGroup(pd0g0Payload), 3), true, 0)
        groupDatas += Triple(Zstd.compress(makeUnpackedPartGroup(pd0g1Payload), 3), true, 0)

        val packedPd1g0 = makeRvzPackedLfgGroup(pd1g0Payload.size, lfgSeed)
        groupDatas += Triple(Zstd.compress(packedPd1g0, 3), true, packedPd1g0.size)
        groupDatas += Triple(Zstd.compress(makeUnpackedPartGroup(pd1g1Payload, 0x000, customExHash), 3), true, 0)

        val fileHeadSize = 0x48
        val discHeadSize = 0xDC
        var cursor = (fileHeadSize + discHeadSize + 3) and 3.inv()
        val groupOffsets = IntArray(groupDatas.size)
        val blobStream = ByteArrayOutputStream()

        fun padTo4(pos: Int, out: ByteArrayOutputStream): Int {
            val aligned = (pos + 3) and 3.inv()
            repeat(aligned - pos) { out.write(0) }
            return aligned
        }

        cursor = padTo4(fileHeadSize + discHeadSize, blobStream) // relative to cursor
        val headerBlob = ByteArrayOutputStream()
        groupDatas.forEachIndexed { idx, (stored, _, _) ->
            groupOffsets[idx] = cursor
            headerBlob.write(stored)
            cursor += stored.size
            cursor = padTo4(cursor, headerBlob)
        }

        // Partition table (1 x 48 bytes)
        val partTableOffset = cursor
        val partBytes = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
            put(partKey)
            // pd0: sectors 14..21 (8 sectors), groupIndex = 4, nGroups = 2
            putInt(14); putInt(8); putInt(4); putInt(2)
            // pd1: sectors 22..29 (8 sectors), groupIndex = 6, nGroups = 2
            putInt(22); putInt(8); putInt(6); putInt(2)
        }.array()
        val sha1 = MessageDigest.getInstance("SHA-1")
        val partHash = sha1.digest(partBytes)
        headerBlob.write(partBytes)
        cursor = padTo4(cursor + partBytes.size, headerBlob)

        // raw_data table (2 entries = 48 bytes)
        val rawDataTableOffset = cursor
        val rawDataUncomp = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(0x80L); putLong(0x4FF80L); putInt(0); putInt(3)
            putLong(0x50000L); putLong(0x20000L); putInt(3); putInt(1)
        }.array()
        val rawDataComp = Zstd.compress(rawDataUncomp, 3)
        headerBlob.write(rawDataComp)
        cursor = padTo4(cursor + rawDataComp.size, headerBlob)

        // rvz_group_t table (8 x 12 bytes)
        val groupTableOffset = cursor
        val groupTableUncomp = ByteBuffer.allocate(groupDatas.size * 12).order(ByteOrder.BIG_ENDIAN).apply {
            groupDatas.forEachIndexed { idx, (stored, isComp, packedSz) ->
                putInt(groupOffsets[idx] ushr 2)
                putInt(if (isComp) (stored.size or Int.MIN_VALUE) else stored.size)
                putInt(packedSz)
            }
        }.array()
        val groupTableComp = Zstd.compress(groupTableUncomp, 3)
        headerBlob.write(groupTableComp)
        val totalFileSize = cursor + groupTableComp.size

        val discHeadBytes = ByteArray(discHeadSize)
        ByteBuffer.wrap(discHeadBytes).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(2) // Wii
            putInt(5) // Zstandard
            putInt(3)
            putInt(chunkSize)
            put(rawRegion0.copyOfRange(0, 0x80))
            putInt(1) // n_part
            putInt(48)
            putLong(partTableOffset.toLong())
            put(partHash)
            putInt(2) // n_raw_data
            putLong(rawDataTableOffset.toLong())
            putInt(rawDataComp.size)
            putInt(groupDatas.size)
            putLong(groupTableOffset.toLong())
            putInt(groupTableComp.size)
            put(0.toByte())
            put(ByteArray(7))
        }
        val discHash = sha1.digest(discHeadBytes)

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

        val fullRvz = ByteArrayOutputStream(totalFileSize).apply {
            write(fileHeadBytes)
            write(discHeadBytes)
            val prePad = ((fileHeadSize + discHeadSize + 3) and 3.inv()) - (fileHeadSize + discHeadSize)
            repeat(prePad) { write(0) }
            write(headerBlob.toByteArray())
        }.toByteArray()

        // Decode RVZ -> ISO
        val decoder = RvzWiaDecoder(ByteArraySeekableSource(fullRvz))
        val meta = decoder.readAndVerifyArchive(verifyHashes = true)
        assertTrue(meta.headerIntegrityVerified)

        val isoStream = ByteArrayOutputStream()
        decoder.streamDiscAsIso(meta) { _, bytes, len ->
            isoStream.write(bytes, 0, len)
        }
        val isoBytes = isoStream.toByteArray()
        assertEquals(isoSize.toInt(), isoBytes.size)
        assertArrayEquals(rawRegion0, isoBytes.copyOfRange(0, 0x50000))
        assertArrayEquals(rawRegion1, isoBytes.copyOfRange(0x50000, 0x70000))

        // Verify AES decryption + LFG + H0/H1/H2 + exception hash override across pd0 and pd1
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val keySpec = SecretKeySpec(partKey, "AES")
        val zeroIv = IvParameterSpec(ByteArray(16))

        fun decryptSector(sectorIndexOnDisc: Int): Pair<ByteArray, ByteArray> {
            val base = sectorIndexOnDisc * 0x8000
            cipher.init(Cipher.DECRYPT_MODE, keySpec, zeroIv)
            val decHash = cipher.doFinal(isoBytes, base, 0x400)
            val dataIv = IvParameterSpec(isoBytes.copyOfRange(base + 0x3D0, base + 0x3E0))
            cipher.init(Cipher.DECRYPT_MODE, keySpec, dataIv)
            val decPayload = cipher.doFinal(isoBytes, base + 0x400, 0x7C00)
            return decHash to decPayload
        }

        // Check pd0 sectors (14..21)
        for (s in 0 until 4) {
            val (decHash, decPay) = decryptSector(14 + s)
            assertArrayEquals(pd0g0Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
            // Verify H0[0] matches SHA-1 of first 0x400 bytes of payload
            val expectedH0 = sha1.digest(decPay.copyOfRange(0, 0x400))
            assertArrayEquals(expectedH0, decHash.copyOfRange(0, 20))
        }
        for (s in 0 until 4) {
            val (_, decPay) = decryptSector(18 + s)
            assertArrayEquals(pd0g1Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
        }

        // Check pd1 group 0 (sectors 22..25, LFG)
        for (s in 0 until 4) {
            val (_, decPay) = decryptSector(22 + s)
            assertArrayEquals(pd1g0Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
        }

        // Check pd1 group 1 (sectors 26..29, literal + custom exception hash override at offset 0x000)
        for (s in 0 until 4) {
            val (decHash, decPay) = decryptSector(26 + s)
            assertArrayEquals(pd1g1Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
            if (s == 0) {
                assertArrayEquals(customExHash, decHash.copyOfRange(0, 20))
            }
        }
    }

    @Test
    fun `parse GameCube ISO header recognizes C2339F3D magic`() {
        val bytes = ByteArray(256)
        "GALE01".toByteArray().copyInto(bytes, 0x00)
        bytes[0x1C] = 0xC2.toByte()
        bytes[0x1D] = 0x33.toByte()
        bytes[0x1E] = 0x9F.toByte()
        bytes[0x1F] = 0x3D.toByte()
        "Super Smash Bros. Melee".toByteArray().copyInto(bytes, 0x20)

        val item = WiiDiscHeaderParser.inspectHeaderBytes(
            bytes = bytes,
            bytesRead = bytes.size,
            fileName = "melee.iso",
            fileSize = 1_459_978_240L,
        )

        assertEquals("GALE01", item.gameId)
        assertEquals("Super Smash Bros. Melee", item.gameTitle)
        assertEquals(DiscRegion.NTSC_U, item.region)
        assertTrue(item.compressionInfo.contains("GameCube"))
    }

    @Test
    fun `RVZ with 4 MiB chunkSize incomplete end cluster and trailing padding in unpackRvzStream decodes cleanly`() = runBlocking {
        // chunkSize = 4 MiB (128 sectors = 2 clusters of 64 sectors per full group).
        // Partition pd0 has 138 sectors:
        //  - Group 0: 128 sectors (2 full clusters -> numExceptLists = 2)
        //  - Group 1: 10 sectors (incomplete end cluster < 64 sectors -> numExceptLists = 1, NOT 2)
        // Group 1 uses RVZPack with 2 trailing padding bytes at the end of the packed stream.
        val chunkSize = 0x400000 // 4 MiB
        val partOffset = 0x60000L
        val pd0StartSector = 16 // 0x80000
        val pd0SectorCount = 138
        val isoSize = 0x80000L + pd0SectorCount * 0x8000L
        val partKey = ByteArray(16) { (0x21 + it).toByte() }

        val rawRegion0 = ByteArray(0x60000)
        "RMCP01".toByteArray().copyInto(rawRegion0, 0x00)
        rawRegion0[0x18] = 0x5D.toByte(); rawRegion0[0x19] = 0x1C.toByte()
        rawRegion0[0x1A] = 0x9E.toByte(); rawRegion0[0x1B] = 0xA3.toByte()
        "Mario Kart Wii\u0000".toByteArray().copyInto(rawRegion0, 0x20)
        ByteBuffer.wrap(rawRegion0, 0x40000, 8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1)
            putInt(0x40020 ushr 2)
        }
        ByteBuffer.wrap(rawRegion0, 0x40020, 8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(partOffset.toInt() ushr 2)
            putInt(0)
        }

        val rawRegion1 = ByteArray(0x20000)
        ByteBuffer.wrap(rawRegion1, 0x2B4, 12).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0x10000 ushr 2)
            putInt(0x20000 ushr 2)
            putInt((pd0SectorCount * 0x8000) ushr 2)
        }

        // Group 0: 128 sectors (2 clusters * 64 sectors)
        val group0Payload = ByteArray(128 * 0x7C00) { ((it * 11 + 3) and 0xFF).toByte() }
        val group0Unpacked = ByteArrayOutputStream().apply {
            // Cluster 0 exception list (0 exceptions)
            write(0); write(0)
            // Cluster 1 exception list (0 exceptions)
            write(0); write(0)
            write(group0Payload)
        }.toByteArray()

        // Group 1: 10 sectors (incomplete end cluster) with 1 exception list + LFG payload + 2 trailing padding bytes
        val group1Sectors = 10
        val group1PayloadSize = group1Sectors * 0x7C00
        val lfgSeed = IntArray(LaggedFibonacciGenerator.SEED_SIZE) { (0x55AA1234 + it * 313) }
        val expectedGroup1Payload = ByteArray(group1PayloadSize)
        LaggedFibonacciGenerator().apply { initialize(lfgSeed) }.getBytes(group1PayloadSize, expectedGroup1Payload, 0)
        val customTailExHash = ByteArray(20) { (0xC0 + it).toByte() }

        // Layout B: 1 exception list (n_exceptions = 1 at offset 0x000) = 24 bytes, followed by RVZPack LFG block, followed by 2 trailing padding bytes
        val group1Packed = ByteArrayOutputStream().apply {
            // Exception list 0 (unpacked): count = 1, offset = 0x000, hash = customTailExHash
            write(0); write(1)
            write(0); write(0)
            write(customTailExHash)
            // LFG chunk: group1PayloadSize | 0x80000000 + 17-int seed
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(group1PayloadSize or Int.MIN_VALUE).array())
            val seedBuf = ByteBuffer.allocate(lfgSeed.size * 4).order(ByteOrder.BIG_ENDIAN)
            lfgSeed.forEach { seedBuf.putInt(it) }
            write(seedBuf.array())
            // Trailing padding bytes that unpackRvzStream must tolerate once outPos == expectedOutSize
            write(0x00)
            write(0xAA)
        }.toByteArray()

        val groupDatas = listOf(
            Triple(Zstd.compress(rawRegion0, 3), true, 0),
            Triple(Zstd.compress(rawRegion1, 3), true, 0),
            Triple(Zstd.compress(group0Unpacked, 3), true, 0),
            Triple(Zstd.compress(group1Packed, 3), true, group1Packed.size),
        )

        val fileHeadSize = 0x48
        val discHeadSize = 0xDC
        fun padTo4(pos: Int, out: ByteArrayOutputStream): Int {
            val aligned = (pos + 3) and 3.inv()
            repeat(aligned - pos) { out.write(0) }
            return aligned
        }

        val headerBlob = ByteArrayOutputStream()
        var cursor = (fileHeadSize + discHeadSize + 3) and 3.inv()
        val groupOffsets = IntArray(groupDatas.size)
        groupDatas.forEachIndexed { idx, (stored, _, _) ->
            groupOffsets[idx] = cursor
            headerBlob.write(stored)
            cursor += stored.size
            cursor = padTo4(cursor, headerBlob)
        }

        val partTableOffset = cursor
        val partBytes = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
            put(partKey)
            // pd0 spans sectors 16..153 (138 sectors), groupIndex = 2, nGroups = 2
            putInt(pd0StartSector); putInt(pd0SectorCount); putInt(2); putInt(2)
            // pd1 unused
            putInt(0); putInt(0); putInt(0); putInt(0)
        }.array()
        val sha1 = MessageDigest.getInstance("SHA-1")
        val partHash = sha1.digest(partBytes)
        headerBlob.write(partBytes)
        cursor = padTo4(cursor + partBytes.size, headerBlob)

        val rawDataTableOffset = cursor
        val rawDataUncomp = ByteBuffer.allocate(48).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(0x80L); putLong(0x5FF80L); putInt(0); putInt(1)
            putLong(0x60000L); putLong(0x20000L); putInt(1); putInt(1)
        }.array()
        val rawDataComp = Zstd.compress(rawDataUncomp, 3)
        headerBlob.write(rawDataComp)
        cursor = padTo4(cursor + rawDataComp.size, headerBlob)

        val groupTableOffset = cursor
        val groupTableUncomp = ByteBuffer.allocate(groupDatas.size * 12).order(ByteOrder.BIG_ENDIAN).apply {
            groupDatas.forEachIndexed { idx, (stored, isComp, packedSz) ->
                putInt(groupOffsets[idx] ushr 2)
                putInt(if (isComp) (stored.size or Int.MIN_VALUE) else stored.size)
                putInt(packedSz)
            }
        }.array()
        val groupTableComp = Zstd.compress(groupTableUncomp, 3)
        headerBlob.write(groupTableComp)
        val totalFileSize = cursor + groupTableComp.size

        val discHeadBytes = ByteArray(discHeadSize)
        ByteBuffer.wrap(discHeadBytes).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(2) // Wii
            putInt(5) // Zstandard
            putInt(3)
            putInt(chunkSize)
            put(rawRegion0.copyOfRange(0, 0x80))
            putInt(1) // n_part
            putInt(48)
            putLong(partTableOffset.toLong())
            put(partHash)
            putInt(2) // n_raw_data
            putLong(rawDataTableOffset.toLong())
            putInt(rawDataComp.size)
            putInt(groupDatas.size)
            putLong(groupTableOffset.toLong())
            putInt(groupTableComp.size)
            put(0.toByte())
            put(ByteArray(7))
        }
        val discHash = sha1.digest(discHeadBytes)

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

        val fullRvz = ByteArrayOutputStream(totalFileSize).apply {
            write(fileHeadBytes)
            write(discHeadBytes)
            val prePad = ((fileHeadSize + discHeadSize + 3) and 3.inv()) - (fileHeadSize + discHeadSize)
            repeat(prePad) { write(0) }
            write(headerBlob.toByteArray())
        }.toByteArray()

        val decoder = RvzWiaDecoder(ByteArraySeekableSource(fullRvz))
        val meta = decoder.readAndVerifyArchive(verifyHashes = true)
        assertTrue(meta.headerIntegrityVerified)

        val isoStream = ByteArrayOutputStream(isoSize.toInt())
        decoder.streamDiscAsIso(meta) { _, bytes, len ->
            isoStream.write(bytes, 0, len)
        }
        val isoBytes = isoStream.toByteArray()
        assertEquals(isoSize.toInt(), isoBytes.size)
        assertArrayEquals(rawRegion0, isoBytes.copyOfRange(0, 0x60000))
        assertArrayEquals(rawRegion1, isoBytes.copyOfRange(0x60000, 0x80000))

        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val keySpec = SecretKeySpec(partKey, "AES")
        val zeroIv = IvParameterSpec(ByteArray(16))
        fun decryptSector(sectorIndexOnDisc: Int): Pair<ByteArray, ByteArray> {
            val base = sectorIndexOnDisc * 0x8000
            cipher.init(Cipher.DECRYPT_MODE, keySpec, zeroIv)
            val decHash = cipher.doFinal(isoBytes, base, 0x400)
            val dataIv = IvParameterSpec(isoBytes.copyOfRange(base + 0x3D0, base + 0x3E0))
            cipher.init(Cipher.DECRYPT_MODE, keySpec, dataIv)
            val decPayload = cipher.doFinal(isoBytes, base + 0x400, 0x7C00)
            return decHash to decPayload
        }

        // Verify both full clusters of Group 0 (sectors 16..143)
        for (s in listOf(0, 63, 64, 127)) {
            val (decHash, decPay) = decryptSector(pd0StartSector + s)
            assertArrayEquals(group0Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
            val expectedH0 = sha1.digest(decPay.copyOfRange(0, 0x400))
            assertArrayEquals(expectedH0, decHash.copyOfRange(0, 20))
        }

        // Verify incomplete 10-sector end cluster of Group 1 (sectors 144..153)
        for (s in 0 until group1Sectors) {
            val (decHash, decPay) = decryptSector(pd0StartSector + 128 + s)
            assertArrayEquals(expectedGroup1Payload.copyOfRange(s * 0x7C00, (s + 1) * 0x7C00), decPay)
            if (s == 0) {
                assertArrayEquals(customTailExHash, decHash.copyOfRange(0, 20))
            } else {
                val expectedH0 = sha1.digest(decPay.copyOfRange(0, 0x400))
                assertArrayEquals(expectedH0, decHash.copyOfRange(0, 20))
            }
        }
    }
}
